package com.phonemod;

import java.io.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

/** Voice and FaceTime calls with any number of people. Audio travels through the relay, except 1-to-1 calls on a server that has the mod and Simple Voice Chat. */
final class Calls {
    private Calls() {}

    static final class Session {
        final UUID id; final boolean video, incoming; volatile boolean active; volatile String mode = "RELAY";
        final Set<UUID> members = ConcurrentHashMap.newKeySet();
        final Map<UUID, Boolean> rMuted = new ConcurrentHashMap<>();
        final Map<UUID, Media.Pic> rPic = new ConcurrentHashMap<>();
        final long created = System.currentTimeMillis(); volatile long startMs, lastFrame; UUID inviter; volatile boolean camBack; volatile Media.Pic myPic; long verCounter; boolean svcOn;
        Session(UUID id, boolean video, boolean incoming) { this.id = id; this.video = video; this.incoming = incoming; }
        int seconds() { return active ? (int) ((System.currentTimeMillis() - startMs) / 1000) : 0; }
    }
    static volatile Session cur;
    static final CallAudio audio = new CallAudio();

    static boolean ringing() { Session s = cur; return s != null && s.incoming && !s.active; }
    static String title(Session s) {
        List<String> n = new ArrayList<>(); for (UUID u : s.members) n.add(Phone.nameOf(u));
        if (n.isEmpty()) return "Call"; return n.size() == 1 ? n.get(0) : n.get(0) + " +" + (n.size() - 1);
    }

    // ---------- starting / answering ----------
    static void start(List<UUID> to, boolean video) {
        if (cur != null || !Phone.relay.authed || to.isEmpty()) return;
        Session s = new Session(UUID.randomUUID(), video, false); s.members.addAll(to); cur = s; Sfx.ringback();
        for (UUID u : to) sendInvite(s, u);
    }
    private static void sendInvite(Session s, UUID who) {
        List<UUID> list = new ArrayList<>(s.members); list.remove(who); list.add(Phone.me());
        Phone.fwd(who, false, false, Proto.K_CALL_INVITE, d -> { RelayClient.putUuid(d, s.id); d.writeByte(s.video ? 1 : 0); d.writeInt(list.size()); for (UUID u : list) RelayClient.putUuid(d, u); });
    }
    static void invite(UUID who) {
        Session s = cur; if (s == null || !s.active || s.members.contains(who)) return;
        s.members.add(who); sendInvite(s, who); ensureMode();
    }
    static void accept() {
        Session s = cur; if (s == null || !s.incoming || s.active) return;
        String mode = "RELAY";
        if (s.members.size() == 1) { UUID p = s.members.iterator().next(); Phone.Pres pr = Phone.presence.get(p); if (Phone.sameServer(p) && Phone.svcReady() && pr != null && pr.svc()) mode = "SVC"; }
        final String m = mode; s.mode = m; Sfx.stop(); s.active = true; s.startMs = System.currentTimeMillis();
        for (UUID u : s.members) Phone.fwd(u, false, false, Proto.K_CALL_ACCEPT, d -> { RelayClient.putUuid(d, s.id); d.writeUTF(m); });
        beginAudio(s);
    }
    static void hangUp() {
        Session s = cur; if (s == null) return;
        boolean declining = s.incoming && !s.active;
        for (UUID u : s.members) Phone.fwd(u, false, false, declining ? Proto.K_CALL_DECLINE : Proto.K_CALL_LEAVE, d -> RelayClient.putUuid(d, s.id));
        end(declining ? 1 : -1);
    }

    private static void beginAudio(Session s) {
        if (s.mode.equals("SVC")) { UUID peer = s.members.iterator().next(); ClientPlayNetworking.send(new SvcCallPayload(peer, true)); s.svcOn = true; audio.stop(); }
        else audio.start(frame -> { Session c = cur; if (c == null || !c.active || !c.mode.equals("RELAY")) return; for (UUID m : c.members) Phone.fwd(m, false, false, Proto.K_AUDIO, d -> d.write(frame)); });
    }
    /** More than two people (or no Simple Voice Chat on the server) means everything goes through the relay. */
    private static void ensureMode() {
        Session s = cur; if (s == null || !s.active || !s.mode.equals("SVC") || s.members.size() < 2) return;
        try { if (s.svcOn) ClientPlayNetworking.send(new SvcCallPayload(Phone.me(), false)); } catch (Throwable ignored) {}
        s.svcOn = false; s.mode = "RELAY"; beginAudio(s);
    }
    private static void end(int dir) {
        Session s = cur; cur = null; if (s == null) return;
        Sfx.stop(); audio.stop(); audio.muted = false; if (Capture.photo == null && Capture.video == null) Capture.setView(0);
        if (s.svcOn) { try { ClientPlayNetworking.send(new SvcCallPayload(Phone.me(), false)); } catch (Throwable ignored) {} }
        if (s.incoming && !s.active) record(s, dir == 1 ? 1 : 2, 0); else record(s, s.incoming ? 1 : 0, s.seconds());
    }
    private static void record(Session s, int dir, int secs) {
        UUID first = s.members.isEmpty() ? s.inviter : s.members.iterator().next(); if (first == null) return;
        Phone.Rec r = new Phone.Rec(); r.uuid = first.toString(); r.name = title(s).isEmpty() ? Phone.nameOf(first) : title(s); r.dir = dir; r.video = s.video; r.t = System.currentTimeMillis(); r.secs = secs;
        Phone.st.history.add(0, r); while (Phone.st.history.size() > 100) Phone.st.history.remove(Phone.st.history.size() - 1);
        if (dir == 2) { Phone.missedUnseen++; Phone.toast("Missed " + (s.video ? "FaceTime" : "call") + " from " + r.name); }
        Phone.save();
    }

    // ---------- in-call controls ----------
    static void toggleMute() { Session s = cur; if (s == null) return; audio.muted = !audio.muted; boolean m = audio.muted; for (UUID u : s.members) Phone.fwd(u, false, false, Proto.K_MUTE, d -> d.writeByte(m ? 1 : 0)); }
    static void setCamBack(boolean back) { Session s = cur; if (s == null) return; s.camBack = back; updateView(); }
    /** FaceTime camera = the game camera in third person. Front = from the front (you), back = from behind. No phone in your off-hand = back camera only. */
    static void updateView() {
        if (Capture.photo != null || Capture.video != null) return; Session s = cur; int want = 0;
        if (s != null && s.video && s.active) want = Phone.offhandFree() ? (s.camBack ? 1 : 2) : 1;
        if (want != Capture.view) Capture.setView(want);
    }
    static void restoreView() { Session s = cur; if (s != null && s.video && s.active) updateView(); else Capture.setView(0); }
    static boolean muted() { return audio.muted; }

    // ---------- frames from the Hud loop ----------
    static final int FW = 144, FH = 192;
    /** Sends your camera picture ~5 times a second. Paused while a screen (like the phone) is open so the phone is never in the picture. */
    static void pumpVideo(long now) {
        Session s = cur; if (s == null || !s.video || !s.active || now - s.lastFrame < 200) return;
        if (net.minecraft.client.Minecraft.getInstance().gui.screen() != null) return;
        if (Capture.grab(FW, FH, rgb -> {
            Media.Pic mine = new Media.Pic("live:me", FW, FH, rgb); mine.ver = ++s.verCounter; s.myPic = mine;
            Capture.io.execute(() -> { byte[] p = Media.packJpeg(FW, FH, rgb, 0.74f); for (UUID m : s.members) Phone.fwd(m, false, false, Proto.K_VIDEO, d -> d.write(p)); });
        })) s.lastFrame = now;
    }
    static void tick() {
        updateView();
        Session s = cur; if (s == null || s.active || System.currentTimeMillis() - s.created < 35000) return;
        if (s.incoming) end(2); else { for (UUID u : s.members) Phone.fwd(u, false, false, Proto.K_CALL_LEAVE, d -> RelayClient.putUuid(d, s.id)); end(-1); }
    }
    static void relayLost() { if (cur != null) end(-1); }

    // ---------- packets from other players ----------
    static void onFwd(UUID from, int kind, DataInputStream in, boolean friend) throws IOException {
        if (!friend) return;
        switch (kind) {
            case Proto.K_CALL_INVITE -> {
                UUID id = RelayClient.getUuid(in); boolean video = in.readByte() == 1; int n = Math.min(in.readInt(), 20); List<UUID> list = new ArrayList<>(); for (int i = 0; i < n; i++) list.add(RelayClient.getUuid(in));
                if (!list.contains(from)) list.add(from);
                Session s = new Session(id, video, true); s.inviter = from; for (UUID u : list) if (!u.equals(Phone.me())) s.members.add(u);
                boolean busy = cur != null; boolean silent = Phone.st.dnd || Phone.muted(from);
                if (busy || silent) { for (UUID u : s.members) Phone.fwd(u, false, false, Proto.K_CALL_DECLINE, d -> RelayClient.putUuid(d, id)); record(s, 2, 0); return; }
                cur = s; Sfx.ring(); Phone.toast((video ? "FaceTime" : "Call") + " from " + Phone.nameOf(from) + " - press H to answer, P for phone");
            }
            case Proto.K_CALL_ACCEPT -> {
                UUID id = RelayClient.getUuid(in); String mode = in.readUTF(); Session s = cur; if (s == null || !s.id.equals(id)) return;
                s.members.add(from);
                if (!s.incoming && !s.active) { s.mode = mode.equals("SVC") ? "SVC" : "RELAY"; Sfx.stop(); s.active = true; s.startMs = System.currentTimeMillis(); beginAudio(s); }
                else if (s.active) ensureMode();
            }
            case Proto.K_CALL_DECLINE, Proto.K_CALL_LEAVE -> {
                UUID id = RelayClient.getUuid(in); Session s = cur; if (s == null || !s.id.equals(id)) return;
                s.members.remove(from); s.rPic.remove(from); s.rMuted.remove(from); Tex.release("live:" + from);
                if (s.members.isEmpty()) { if (s.incoming && !s.active) end(2); else end(-1); }
            }
            case Proto.K_AUDIO -> { Session s = cur; if (s != null && s.active && s.mode.equals("RELAY") && s.members.contains(from)) audio.play(from, in.readAllBytes()); }
            case Proto.K_MUTE -> { Session s = cur; if (s != null) s.rMuted.put(from, in.readByte() == 1); }
            case Proto.K_VIDEO -> {
                Session s = cur; if (s == null || !s.active || !s.video || !s.members.contains(from)) return;
                Media.Img im = Media.unpackJpeg(in.readAllBytes()); Media.Pic p = new Media.Pic("live:" + from, im.w, im.h, im.rgb); p.ver = ++s.verCounter; s.rPic.put(from, p);
            }
            default -> {}
        }
    }
}
