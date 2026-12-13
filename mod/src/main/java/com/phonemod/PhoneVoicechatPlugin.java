package com.phonemod;

import de.maxhenkel.voicechat.api.Group;
import de.maxhenkel.voicechat.api.VoicechatApi;
import de.maxhenkel.voicechat.api.VoicechatConnection;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.VoicechatServerApi;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.VoicechatServerStartedEvent;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Loaded by Simple Voice Chat on servers that have both mods. Pairs two players into an isolated (private) voice group. */
public class PhoneVoicechatPlugin implements VoicechatPlugin {
    private static volatile VoicechatServerApi api;
    private static final Map<UUID, UUID> wants = new ConcurrentHashMap<>();   // player -> peer they want to talk to
    private static final Map<UUID, Group> groups = new ConcurrentHashMap<>(); // player -> their call group

    @Override public String getPluginId() { return "phonemod"; }
    @Override public void initialize(VoicechatApi a) {}
    @Override public void registerEvents(EventRegistration reg) {
        reg.registerEvent(VoicechatServerStartedEvent.class, e -> api = e.getVoicechat());
    }

    static void handle(UUID me, SvcCallPayload p) {
        VoicechatServerApi a = api;
        if (a == null) return;
        if (!p.join()) {
            wants.remove(me);
            Group g = groups.remove(me);
            VoicechatConnection c = a.getConnectionOf(me);
            if (c != null && g != null && c.getGroup() != null && c.getGroup().getId().equals(g.getId())) c.setGroup(null);
            return;
        }
        UUID peer = p.peer();
        if (peer.equals(me)) return;
        if (me.equals(wants.get(peer))) { // both sides asked for each other -> create the private group
            VoicechatConnection c1 = a.getConnectionOf(me), c2 = a.getConnectionOf(peer);
            if (c1 == null || c2 == null) return;
            Group g = a.groupBuilder().setPersistent(false).setName("Phone call").setType(Group.Type.ISOLATED).build();
            c1.setGroup(g); c2.setGroup(g);
            groups.put(me, g); groups.put(peer, g);
            wants.remove(peer);
        } else {
            wants.put(me, peer);
        }
    }
}
