package com.phonemod;

/** Wire constants shared with Relay.java. FWD "kinds" are opaque to the relay. */
final class Proto {
    private Proto() {}
    static final String DEFAULT_RELAY = "78.154.103.28:15944";
    // relay packet types
    static final int AUTH = 1, FRIENDS = 2, BLOCKS = 3, LOOKUP = 4, PRESENCE = 5, FWD = 6, SHARE_SET = 7, POS = 8;
    static final int CHALLENGE = 0, AUTH_OK = 100, AUTH_FAIL = 101;
    // FWD kinds
    static final int K_REQ = 1, K_REQ_ACC = 2, K_UNFRIEND = 3, K_TEXT = 4, K_GTEXT = 5, K_GINFO = 6, K_GLEAVE = 7,
            K_CALL_INVITE = 8, K_CALL_ACCEPT = 9, K_CALL_LEAVE = 10, K_CALL_DECLINE = 11, K_AUDIO = 12, K_VIDEO = 13,
            K_CAM = 14, K_MUTE = 15, K_WAYPOINT = 16, K_MEDIA = 17;
    static final int CHUNK = 48 * 1024;
}
