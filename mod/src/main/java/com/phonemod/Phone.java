package com.phonemod;

import com.google.gson.*;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.chat.Component;

/** Phone brain: saved data, friends, messages, groups, media, maps and sharing. Calls are in Calls.java. */
public final class Phone {
    private Phone() {}

    // ================= saved data =================
    public static class Friend { public String name; public boolean muted; }
    public static class Group { public String name, owner; public List<String> members = new ArrayList<>(); }
    public static class Msg { public boolean mine; public String from; public int type; public String text, media; public long t; }   // type 0 text, 1 photo, 2 video, 3 system
    public static class Rec { public String uuid, name; public int dir; public boolean video; public long t; public int secs; }       // dir 0 out, 1 in, 2 missed
    public static class Wp { public String name, dim, from; public double x, y, z; }
    public static class Item { public String id; public int type; public long t; }
    public static class State {
        public String relay = Proto.DEFAULT_RELAY;
        public boolean dnd, dark = true, minimap = true, activity = true, swapRB;
        public int wallpaper, textSize = 1; public String wallFile = "";
        public Map<String, Friend> friends = new LinkedHashMap<>();
        public Map<String, String> inReq = new LinkedHashMap<>(), outReq = new LinkedHashMap<>(), blocked = new LinkedHashMap<>(), names = new HashMap<>();
        public Map<String, Group> groups = new LinkedHashMap<>();
        public Set<String> mapServers = new HashSet<>();
        public Map<String, List<Wp>> wps = new HashMap<>();
        public Map<String, Set<String>> sharing = new HashMap<>();
        public List<Rec> history = new ArrayList<>();
        public List<Item> gallery = new ArrayList<>();
    }
    public static State st = new State();
    public static final Map<String, List<Msg>> chats = new ConcurrentHashMap<>();
    private static final Path DIR = FabricLoader.getInstance().getConfigDir().resolve("phonemod");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static volatile boolean dirty; private static int ticks;

    public static void load() {
        try {
            Files.createDirectories(DIR.resolve("media"));
            Path f = DIR.resolve("phone.json"); if (Files.exists(f)) { State s = GSON.fromJson(Files.readString(f), State.class); if (s != null) st = s; }
            Path c = DIR.resolve("chats.json");
            if (Files.exists(c)) { Map<String, List<Msg>> m = GSON.fromJson(Files.readString(c), new com.google.gson.reflect.TypeToken<Map<String, List<Msg>>>() {}.getType()); if (m != null) for (var e : m.entrySet()) chats.put(e.getKey(), new CopyOnWriteArrayList<>(e.getValue())); }
        } catch (Exception e) { System.err.println("[phonemod] could not read saved data: " + e); }
    }
    public static void save() { dirty = true; }
    private static synchronized void saveNow() {
        dirty = false;
        try { Files.createDirectories(DIR); Files.writeString(DIR.resolve("phone.json"), GSON.toJson(st)); Files.writeString(DIR.resolve("chats.json"), GSON.toJson(chats)); } catch (IOException ignored) {}
    }

    // ================= runtime data =================
    public static final RelayClient relay = new RelayClient();
    public record Pres(String srv, String display, boolean svc) {}
    public record Pos(double x, double y, double z, String dim, long t) {}
    public static final Map<UUID, Pres> presence = new ConcurrentHashMap<>();
    public static final Map<UUID, Pos> friendPos = new ConcurrentHashMap<>();
    public static final Map<String, Integer> unread = new ConcurrentHashMap<>();
    public static int missedUnseen;
    private static final Set<String> lookups = ConcurrentHashMap.newKeySet();
    private static String lastSid = ""; private static boolean lastSvc, lastAct = true;

    // ================= helpers =================
    public static String serverKey(Minecraft mc) { ServerData sd = mc.getCurrentServer(); if (sd != null) return sd.ip.toLowerCase(Locale.ROOT); return mc.level != null ? "singleplayer" : ""; }
    public static String serverKey() { return serverKey(Minecraft.getInstance()); }
    private static final Map<String, String> sidCache = new HashMap<>();
    /** Short hash of the server address: what goes over the wire so friends can tell if you share a server without exposing it. */
    public static String serverId() {
        String k = serverKey(); if (k.isEmpty()) return "";
        return sidCache.computeIfAbsent(k, x -> { try { byte[] h = MessageDigest.getInstance("SHA-256").digest(x.getBytes()); StringBuilder b = new StringBuilder(); for (int i = 0; i < 6; i++) b.append(String.format("%02x", h[i])); return b.toString(); } catch (Exception e) { return x; } });
    }
    public static String dimId(Minecraft mc) { return mc.level.dimension().identifier().toString(); }
    public static boolean svcInstalled() { return FabricLoader.getInstance().isModLoaded("voicechat"); }
    public static boolean svcReady() { try { return svcInstalled() && ClientPlayNetworking.canSend(SvcCallPayload.TYPE); } catch (Throwable t) { return false; } }
    public static UUID me() { Minecraft mc = Minecraft.getInstance(); return mc.player == null ? new UUID(0, 0) : mc.player.getUUID(); }
    public static String myName() { return Minecraft.getInstance().getUser().getName(); }
    public static String nameOf(UUID u) { String s = u.toString(); Friend f = st.friends.get(s); if (f != null) return f.name; String n = st.names.get(s); return n == null ? "Unknown" : n; }
    public static void toast(String s) { Minecraft mc = Minecraft.getInstance(); mc.execute(() -> { if (mc.player != null) mc.player.sendOverlayMessage(Component.literal(s)); }); }
    public static boolean online(UUID u) { Pres p = presence.get(u); return p != null && !p.srv.equals("~offline"); }
    public static boolean sameServer(UUID u) { Pres p = presence.get(u); String k = serverId(); return p != null && !k.isEmpty() && p.srv.equals(k); }
    public static String where(UUID u) { Pres p = presence.get(u); if (p == null || p.srv.equals("~offline")) return "Offline"; return p.display.isEmpty() ? "Online" : "Playing on " + p.display; }
    public static String serverDisplay() { String k = serverKey(); return k.equals("singleplayer") ? "Singleplayer" : k; }
    public static boolean offhandFree() { Minecraft mc = Minecraft.getInstance(); return mc.player != null && mc.player.getOffhandItem().isEmpty(); }
    /** When a photo, video or message was made (0 if unknown). */
    public static long mediaTime(String id) { for (Item i : st.gallery) if (i.id.equals(id)) return i.t; for (List<Msg> l : chats.values()) for (Msg m : l) if (id.equals(m.media)) return m.t; return 0; }
    public static boolean isFriend(UUID u) { return st.friends.containsKey(u.toString()); }

    // ================= lifecycle =================
    public static void tick(Minecraft mc) {
        if (mc.level == null || mc.player == null) return;
        relay.ensureStarted();
        String sid = serverId(); boolean svc = svcReady();
        if (!sid.equals(lastSid) || svc != lastSvc || st.activity != lastAct) { lastSid = sid; lastSvc = svc; lastAct = st.activity; friendPos.clear(); if (relay.authed) { sendPresence(); resendShares(); } }
        if (++ticks % 20 == 0 && relay.authed && st.mapServers.contains(sid) && !shareSet(sid).isEmpty()) {
            double x = mc.player.getX(), y = mc.player.getY(), z = mc.player.getZ(); String dim = dimId(mc);
            relay.send(Proto.POS, d -> { d.writeDouble(x); d.writeDouble(y); d.writeDouble(z); d.writeUTF(dim); });
        }
        if (ticks % 100 == 0 && dirty) saveNow();
        if (ticks % 600 == 0 && relay.authed) sendPresence(); // keep-alive so the relay never times us out
        Calls.tick();
    }
    private static Set<String> shareSet(String sid) { return st.sharing.computeIfAbsent(sid, k -> new HashSet<>()); }
    static void sendPresence() { String s = lastSid; String disp = st.activity ? serverDisplay() : ""; boolean v = lastSvc; relay.send(Proto.PRESENCE, d -> { d.writeUTF(s); d.writeUTF(disp); d.writeBoolean(v); }); }
    private static void resendShares() {
        for (Set<String> set : st.sharing.values()) for (String u : set) relay.send(Proto.SHARE_SET, d -> { RelayClient.putUuid(d, UUID.fromString(u)); d.writeUTF(""); d.writeBoolean(false); });
        if (!st.mapServers.contains(lastSid)) return;
        for (String u : shareSet(lastSid)) relay.send(Proto.SHARE_SET, d -> { RelayClient.putUuid(d, UUID.fromString(u)); d.writeUTF(lastSid); d.writeBoolean(true); });
    }
    static void sendLists() {
        relay.send(Proto.FRIENDS, d -> { d.writeInt(st.friends.size()); for (String u : st.friends.keySet()) RelayClient.putUuid(d, UUID.fromString(u)); });
        relay.send(Proto.BLOCKS, d -> { d.writeInt(st.blocked.size()); for (String u : st.blocked.keySet()) RelayClient.putUuid(d, UUID.fromString(u)); });
    }
    public static void onRelayReady() { sendLists(); sendPresence(); resendShares(); }
    public static void onRelayLost() { presence.clear(); friendPos.clear(); Calls.relayLost(); }

    /** Sends an opaque packet to a player through the relay. open=true lets non-friends reach you (used for friend requests and group traffic). */
    public static void fwd(UUID to, boolean open, boolean queue, int kind, RelayClient.W w) {
        relay.send(Proto.FWD, d -> { RelayClient.putUuid(d, to); d.writeByte(open ? 1 : 0); d.writeByte(queue ? 1 : 0); d.writeByte(kind); w.write(d); });
    }

    // ================= incoming =================
    public static void onPacket(int type, DataInputStream in) throws IOException {
        switch (type) {
            case Proto.PRESENCE -> { UUID u = RelayClient.getUuid(in); String s = in.readUTF(), disp = in.readUTF(); boolean v = in.readBoolean(); presence.put(u, new Pres(s, disp, v)); if (s.equals("~offline")) friendPos.remove(u); }
            case Proto.LOOKUP -> onLookup(in);
            case Proto.POS -> { UUID f = RelayClient.getUuid(in); friendPos.put(f, new Pos(in.readDouble(), in.readDouble(), in.readDouble(), in.readUTF(), System.currentTimeMillis())); }
            case Proto.FWD -> { UUID from = RelayClient.getUuid(in); int kind = in.readUnsignedByte(); onFwd(from, kind, in); }
            default -> {}
        }
    }

    private static void onLookup(DataInputStream in) throws IOException {
        String q = in.readUTF(); boolean found = in.readBoolean();
        if (!lookups.remove(q.toLowerCase())) return;
        if (!found) { toast("Could not find a player called " + q); return; }
        UUID u = RelayClient.getUuid(in); String n = in.readUTF(); String s = u.toString();
        if (u.equals(me())) { toast("That's you"); return; }
        if (st.friends.containsKey(s)) { toast(n + " is already your friend"); return; }
        if (st.blocked.containsKey(s)) { toast("Unblock " + n + " first"); return; }
        st.names.put(s, n);
        if (st.inReq.containsKey(s)) { acceptRequest(u); return; }
        st.outReq.put(s, n); save();
        fwd(u, true, true, Proto.K_REQ, d -> d.writeUTF(myName())); toast("Friend request sent to " + n);
    }

    private static void onFwd(UUID from, int kind, DataInputStream in) throws IOException {
        String fs = from.toString(); boolean friend = st.friends.containsKey(fs);
        switch (kind) {
            case Proto.K_REQ -> {
                String name = in.readUTF(); if (!name.matches("[A-Za-z0-9_]{1,16}") || st.blocked.containsKey(fs) || friend) return;
                st.names.put(fs, name);
                if (st.outReq.containsKey(fs)) { st.outReq.remove(fs); addFriend(from, name); fwd(from, true, true, Proto.K_REQ_ACC, d -> d.writeUTF(myName())); return; }
                st.inReq.put(fs, name); save(); toast("Friend request from " + name);
            }
            case Proto.K_REQ_ACC -> { String name = in.readUTF(); if (st.outReq.remove(fs) != null) { st.names.put(fs, name); addFriend(from, name); toast(name + " accepted your request"); } }
            case Proto.K_UNFRIEND -> { if (friend) { st.friends.remove(fs); shareSet(lastSid).remove(fs); presence.remove(from); friendPos.remove(from); save(); sendLists(); } st.outReq.remove(fs); st.inReq.remove(fs); }
            case Proto.K_TEXT -> { if (friend) addMsg(fs, from, 0, in.readUTF(), null); }
            case Proto.K_GTEXT -> { UUID g = RelayClient.getUuid(in); String t = in.readUTF(); Group gr = st.groups.get(g.toString()); if (gr != null && gr.members.contains(fs)) addMsg(g.toString(), from, 0, t, null); }
            case Proto.K_GINFO -> {
                UUID g = RelayClient.getUuid(in); String name = in.readUTF(); UUID owner = RelayClient.getUuid(in); int n = Math.min(in.readInt(), 50);
                List<String> mem = new ArrayList<>(); for (int i = 0; i < n; i++) mem.add(RelayClient.getUuid(in).toString());
                Group old = st.groups.get(g.toString());
                if (old != null && !old.owner.equals(fs)) return;               // only the owner can change a group
                if (!mem.contains(me().toString()) || name.length() > 32) return;
                Group gr = new Group(); gr.name = name; gr.owner = owner.toString(); gr.members = mem; st.groups.put(g.toString(), gr); save();
                if (old == null) toast("You were added to the group " + name);
            }
            case Proto.K_GLEAVE -> { UUID g = RelayClient.getUuid(in); Group gr = st.groups.get(g.toString()); if (gr != null) { gr.members.remove(fs); save(); } }
            case Proto.K_WAYPOINT -> {
                if (!friend) return; Wp w = new Wp(); w.name = in.readUTF(); w.x = in.readDouble(); w.y = in.readDouble(); w.z = in.readDouble(); w.dim = in.readUTF(); String sid = in.readUTF(); w.from = nameOf(from);
                st.wps.computeIfAbsent(sid, k -> new ArrayList<>()).add(w); save(); toast(w.from + " shared a pin: " + w.name);
            }
            case Proto.K_MEDIA -> { if (friend || st.groups.size() > 0) onMediaChunk(from, in); }
            default -> Calls.onFwd(from, kind, in, friend);
        }
    }

    // ================= friends =================
    private static void addFriend(UUID u, String name) { Friend f = new Friend(); f.name = name; st.friends.put(u.toString(), f); st.inReq.remove(u.toString()); st.outReq.remove(u.toString()); save(); sendLists(); }
    public static void requestByName(String name) { name = name.trim(); if (name.isEmpty()) return; lookups.add(name.toLowerCase()); final String q = name; relay.send(Proto.LOOKUP, d -> d.writeUTF(q)); }
    public static void acceptRequest(UUID u) { String n = st.inReq.getOrDefault(u.toString(), nameOf(u)); addFriend(u, n); fwd(u, true, true, Proto.K_REQ_ACC, d -> d.writeUTF(myName())); }
    public static void declineRequest(UUID u) { st.inReq.remove(u.toString()); save(); }
    public static void cancelRequest(UUID u) { st.outReq.remove(u.toString()); save(); }
    public static void unfriend(UUID u) { String s = u.toString(); st.friends.remove(s); shareSet(lastSid).remove(s); presence.remove(u); friendPos.remove(u); save(); sendLists(); fwd(u, true, true, Proto.K_UNFRIEND, d -> {}); }
    public static void block(UUID u) { String n = nameOf(u); unfriend(u); st.inReq.remove(u.toString()); st.blocked.put(u.toString(), n); save(); sendLists(); }
    public static void unblock(UUID u) { st.blocked.remove(u.toString()); save(); sendLists(); }
    public static void setMuted(UUID u, boolean m) { Friend f = st.friends.get(u.toString()); if (f != null) { f.muted = m; save(); } }
    public static boolean muted(UUID u) { Friend f = st.friends.get(u.toString()); return f != null && f.muted; }

    // ================= messages & groups =================
    static void addMsg(String conv, UUID from, int type, String text, String media) {
        Msg m = new Msg(); m.mine = from.equals(me()); m.from = from.toString(); m.type = type; m.text = text; m.media = media; m.t = System.currentTimeMillis();
        chats.computeIfAbsent(conv, k -> new CopyOnWriteArrayList<>()).add(m); save();
        if (!m.mine) { unread.merge(conv, 1, Integer::sum); boolean mute = muted(from); if (!mute) toast(convName(conv) + (conv.equals(from.toString()) ? "" : " / " + nameOf(from)) + ": " + (type == 0 ? text : type == 1 ? "[photo]" : "[video]")); }
    }
    public static String convName(String conv) { Group g = st.groups.get(conv); if (g != null) return g.name; try { return nameOf(UUID.fromString(conv)); } catch (Exception e) { return "Chat"; } }
    public static boolean isGroup(String conv) { return st.groups.containsKey(conv); }
    public static List<UUID> recipients(String conv) {
        List<UUID> r = new ArrayList<>(); Group g = st.groups.get(conv);
        if (g != null) { for (String m : g.members) if (!m.equals(me().toString())) r.add(UUID.fromString(m)); } else r.add(UUID.fromString(conv));
        return r;
    }
    public static void sendText(String conv, String text) {
        text = text.trim(); if (text.isEmpty() || text.length() > 400) return; final String t = text;
        if (isGroup(conv)) { UUID g = UUID.fromString(conv); for (UUID m : recipients(conv)) fwd(m, true, true, Proto.K_GTEXT, d -> { RelayClient.putUuid(d, g); d.writeUTF(t); }); }
        else fwd(UUID.fromString(conv), false, true, Proto.K_TEXT, d -> d.writeUTF(t));
        addMsg(conv, me(), 0, t, null);
    }
    private static void sendGroupInfo(String gid, Group gr) {
        UUID g = UUID.fromString(gid);
        for (String m : gr.members) if (!m.equals(me().toString())) fwd(UUID.fromString(m), true, true, Proto.K_GINFO, d -> { RelayClient.putUuid(d, g); d.writeUTF(gr.name); RelayClient.putUuid(d, UUID.fromString(gr.owner)); d.writeInt(gr.members.size()); for (String x : gr.members) RelayClient.putUuid(d, UUID.fromString(x)); });
    }
    public static String createGroup(String name, Collection<UUID> members) {
        Group gr = new Group(); gr.name = name.isBlank() ? "New group" : name.trim(); gr.owner = me().toString(); gr.members.add(me().toString()); for (UUID u : members) gr.members.add(u.toString());
        String id = UUID.randomUUID().toString(); st.groups.put(id, gr); save(); sendGroupInfo(id, gr); return id;
    }
    public static void addToGroup(String gid, UUID u) { Group gr = st.groups.get(gid); if (gr == null || !gr.owner.equals(me().toString()) || gr.members.contains(u.toString()) || gr.members.size() >= 30) return; gr.members.add(u.toString()); save(); sendGroupInfo(gid, gr); }
    public static void leaveGroup(String gid) {
        Group gr = st.groups.remove(gid); if (gr == null) return; UUID g = UUID.fromString(gid);
        for (String m : gr.members) if (!m.equals(me().toString())) fwd(UUID.fromString(m), true, true, Proto.K_GLEAVE, d -> RelayClient.putUuid(d, g));
        chats.remove(gid); save();
    }

    // ================= media =================
    private static Path mediaFile(String id) { return DIR.resolve("media").resolve(id.replaceAll("[^0-9a-f-]", "") + ".bin"); }
    public static String saveMedia(byte[] blob, int type) {
        String id = UUID.randomUUID().toString();
        try { Files.write(mediaFile(id), blob); } catch (IOException e) { return null; }
        Item it = new Item(); it.id = id; it.type = type; it.t = System.currentTimeMillis(); st.gallery.add(it); save(); return id;
    }
    public static void deleteMedia(String id) { st.gallery.removeIf(i -> i.id.equals(id)); try { Files.deleteIfExists(mediaFile(id)); } catch (IOException ignored) {} decoded.remove(id); Tex.release("m:" + id); save(); }
    static byte[] readMedia(String id) { try { return Files.readAllBytes(mediaFile(id)); } catch (IOException e) { return null; } }

    public static final class Decoded { public int w, h, fps; public int liveIdx = -1; public Media.Pic thumb, live; public List<int[]> frames = new ArrayList<>(); public byte[] audio; }
    private static final Map<String, Decoded> decoded = new LinkedHashMap<>(16, 0.75f, true) { protected boolean removeEldestEntry(Map.Entry<String, Decoded> e) { if (size() > 14) { Tex.release("m:" + e.getKey()); return true; } return false; } };
    /** Photo: one rect list. Video: one per frame + audio. Null if the file is missing or damaged. */
    public static synchronized Decoded decode(String id, int type) {
        Decoded d = decoded.get(id); if (d != null) return d;
        byte[] b = readMedia(id); if (b == null) return null;
        try {
            d = new Decoded();
            if (type == 1) { Media.Img i = Media.unpackAny(b); d.w = i.w; d.h = i.h; d.frames.add(i.rgb); }
            else { Media.VideoJ v = Media.unpackVideoAny(b); if (v.frames.isEmpty()) return null; d.w = v.frames.get(0).w; d.h = v.frames.get(0).h; d.fps = Math.max(1, v.fps); d.audio = v.audio; for (Media.Img f : v.frames) d.frames.add(f.rgb); }
            d.thumb = new Media.Pic("m:" + id, d.w, d.h, d.frames.get(0)); d.live = new Media.Pic("m:" + id + ":live", d.w, d.h, d.frames.get(0));
            decoded.put(id, d); return d;
        } catch (IOException e) { return null; }
    }

    public static void sendMedia(String conv, String id, int type) {
        byte[] blob = readMedia(id); if (blob == null) return;
        if (blob.length > 15 * Proto.CHUNK) { toast("That video is too big to send"); return; }
        addMsg(conv, me(), type, null, id);
        UUID mid = UUID.fromString(id), gid = isGroup(conv) ? UUID.fromString(conv) : new UUID(0, 0); boolean grp = isGroup(conv); List<UUID> to = recipients(conv);
        new Thread(() -> {
            int total = (blob.length + Proto.CHUNK - 1) / Proto.CHUNK;
            for (UUID r : to) for (int i = 0; i < total; i++) {
                int off = i * Proto.CHUNK, len = Math.min(Proto.CHUNK, blob.length - off); final int idx = i;
                fwd(r, grp, true, Proto.K_MEDIA, d -> { RelayClient.putUuid(d, mid); d.writeByte(type); d.writeInt(idx); d.writeInt(total); RelayClient.putUuid(d, gid); d.writeInt(len); d.write(blob, off, len); });
                try { Thread.sleep(25); } catch (InterruptedException ignored) {}
            }
        }, "phonemod-media").start();
    }
    private static final class Asm { final byte[][] parts; int got; final int type; final UUID gid; Asm(int n, int type, UUID gid) { parts = new byte[n][]; this.type = type; this.gid = gid; } }
    private static final Map<String, Asm> assembling = new ConcurrentHashMap<>();
    private static void onMediaChunk(UUID from, DataInputStream in) throws IOException {
        UUID mid = RelayClient.getUuid(in); int type = in.readUnsignedByte(), idx = in.readInt(), total = in.readInt(); UUID gid = RelayClient.getUuid(in); int len = in.readInt();
        if ((type != 1 && type != 2) || total < 1 || total > 16 || idx < 0 || idx >= total || len < 0 || len > Proto.CHUNK) return;
        byte[] data = new byte[len]; in.readFully(data);
        String key = from + ":" + mid; Asm a = assembling.computeIfAbsent(key, k -> new Asm(total, type, gid));
        if (a.parts.length != total || a.parts[idx] != null) return;
        a.parts[idx] = data; a.got++;
        if (a.got < total) return;
        assembling.remove(key); ByteArrayOutputStream o = new ByteArrayOutputStream(); for (byte[] p : a.parts) o.write(p);
        String conv = a.gid.getMostSignificantBits() == 0 && a.gid.getLeastSignificantBits() == 0 ? from.toString() : a.gid.toString();
        if (!conv.equals(from.toString()) && (st.groups.get(conv) == null || !st.groups.get(conv).members.contains(from.toString()))) return;
        try { Files.write(mediaFile(mid.toString()), o.toByteArray()); } catch (IOException e) { return; }
        addMsg(conv, from, a.type, null, mid.toString());
    }

    // ================= maps, pins & location sharing =================
    public static boolean mapOn() { return st.mapServers.contains(serverId()); }
    public static void setMap(boolean on) { String s = serverId(); if (on) st.mapServers.add(s); else { stopAllSharing(); st.mapServers.remove(s); } save(); resendShares(); }
    public static boolean isSharing(UUID u) { return shareSet(serverId()).contains(u.toString()); }
    public static boolean anySharing() { return st.sharing.values().stream().anyMatch(s -> !s.isEmpty()); }
    public static void toggleShare(UUID u) {
        String sid = serverId(); if (!st.mapServers.contains(sid) || !isFriend(u)) return;
        boolean on = shareSet(sid).add(u.toString()); if (!on) { shareSet(sid).remove(u.toString()); friendPos.remove(u); }
        final boolean fon = on; relay.send(Proto.SHARE_SET, d -> { RelayClient.putUuid(d, u); d.writeUTF(sid); d.writeBoolean(fon); }); save();
    }
    /** The big red button: stops sharing with everyone, everywhere. */
    public static void stopAllSharing() {
        for (Set<String> set : st.sharing.values()) for (String u : set) relay.send(Proto.SHARE_SET, d -> { RelayClient.putUuid(d, UUID.fromString(u)); d.writeUTF(""); d.writeBoolean(false); });
        st.sharing.clear(); friendPos.clear(); save();
    }
    public static List<Wp> waypoints() { return st.wps.computeIfAbsent(serverId(), k -> new ArrayList<>()); }
    public static void addWaypoint(String name) {
        Minecraft mc = Minecraft.getInstance(); if (mc.player == null || name.isBlank()) return;
        Wp w = new Wp(); w.name = name.trim(); w.x = mc.player.getX(); w.y = mc.player.getY(); w.z = mc.player.getZ(); w.dim = dimId(mc); waypoints().add(w); save();
    }
    public static void shareWaypoint(Wp w, UUID to) { String sid = serverId(); fwd(to, false, true, Proto.K_WAYPOINT, d -> { d.writeUTF(w.name); d.writeDouble(w.x); d.writeDouble(w.y); d.writeDouble(w.z); d.writeUTF(w.dim); d.writeUTF(sid); }); }

    /** Navigation target for the minimap arrow. Either a pin or a friend (followed live). */
    public static final class Nav { public String name; public double x, y, z; public String dim; public UUID friend; }
    public static volatile Nav nav;
    public static void navigateTo(Wp w) { Nav n = new Nav(); n.name = w.name; n.x = w.x; n.y = w.y; n.z = w.z; n.dim = w.dim; nav = n; }
    public static void navigateTo(UUID f) { Nav n = new Nav(); n.name = nameOf(f); n.friend = f; nav = n; }
    /** {x, z} of the target right now, or null. */
    public static double[] navPos() {
        Nav n = nav; if (n == null) return null;
        if (n.friend != null) { Pos p = friendPos.get(n.friend); return p == null ? null : new double[]{p.x(), p.z()}; }
        return new double[]{n.x, n.z};
    }
}
