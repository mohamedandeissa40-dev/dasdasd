package com.phonemod;

import java.io.*;
import java.net.Socket;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;

/** TCP connection to the relay (Relay.java v2). */
public class RelayClient {
    public interface W { void write(DataOutputStream o) throws IOException; }
    public volatile boolean authed;
    public volatile String status = "Not connected";
    private volatile Socket socket;
    private volatile DataOutputStream out;
    private volatile boolean started;

    public void ensureStarted() {
        if (started) return; started = true;
        Thread t = new Thread(this::loop, "phonemod-relay"); t.setDaemon(true); t.start();
    }
    public void reconnect() { Socket s = socket; if (s != null) try { s.close(); } catch (IOException ignored) {} }

    public void send(int type, W w) {
        DataOutputStream o = out; if (o == null || (!authed && type != Proto.AUTH)) return;
        try {
            ByteArrayOutputStream b = new ByteArrayOutputStream(); w.write(new DataOutputStream(b));
            synchronized (this) { o.writeInt(b.size() + 1); o.writeByte(type); o.write(b.toByteArray()); o.flush(); }
        } catch (IOException e) { reconnect(); }
    }
    static void putUuid(DataOutputStream d, UUID u) throws IOException { d.writeLong(u.getMostSignificantBits()); d.writeLong(u.getLeastSignificantBits()); }
    static UUID getUuid(DataInputStream d) throws IOException { return new UUID(d.readLong(), d.readLong()); }

    private static void mojangJoin(String challenge) throws Exception {
        Minecraft mc = Minecraft.getInstance(); User u = mc.getUser();
        mc.services().sessionService().joinServer(u.getProfileId(), u.getAccessToken(), challenge);
    }

    private void loop() {
        int backoff = 2000;
        while (true) {
            authed = false;
            try {
                String addr = Phone.st.relay.trim(); String h = addr; int port = 25599; int i = addr.lastIndexOf(':');
                if (i > 0) { h = addr.substring(0, i); port = Integer.parseInt(addr.substring(i + 1)); }
                status = "Connecting…";
                try (Socket s = new Socket(h, port)) {
                    s.setTcpNoDelay(true); socket = s;
                    DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
                    out = new DataOutputStream(new BufferedOutputStream(s.getOutputStream()));
                    in.readInt(); in.readByte(); String challenge = in.readUTF();
                    mojangJoin(challenge);
                    String name = Minecraft.getInstance().getUser().getName();
                    send(Proto.AUTH, d -> d.writeUTF(name));
                    in.readInt(); int t = in.readByte();
                    if (t != Proto.AUTH_OK) { status = "Login refused by relay"; throw new IOException("auth"); }
                    getUuid(in); in.readUTF();
                    authed = true; status = "Connected"; backoff = 2000; Phone.onRelayReady();
                    while (true) {
                        int len = in.readInt(); int type = in.readByte(); byte[] body = new byte[len - 1]; in.readFully(body);
                        try { Phone.onPacket(type, new DataInputStream(new ByteArrayInputStream(body))); } catch (IOException bad) { /* ignore malformed packet */ }
                    }
                }
            } catch (Exception e) { if (!"Login refused by relay".equals(status)) status = "Relay offline - retrying"; }
            authed = false; out = null; Phone.onRelayLost();
            try { Thread.sleep(backoff); } catch (InterruptedException ignored) {}
            backoff = Math.min(backoff * 2, 30000);
        }
    }
}
