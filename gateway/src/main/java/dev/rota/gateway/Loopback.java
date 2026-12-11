package dev.rota.gateway;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;

/** Loopback-only rule of the gateway: it listens on, and forwards to, this machine only. */
final class Loopback {

    private Loopback() {
    }

    static void requireHost(String host, String what) {
        boolean loopback;
        try {
            loopback = host != null && ("localhost".equalsIgnoreCase(host) || InetAddress.getByName(host).isLoopbackAddress());
        } catch (UnknownHostException e) {
            loopback = false;
        }
        if (!loopback) {
            throw new IllegalStateException(what + " must be a loopback address (P27: gateway is loopback only), was " + host);
        }
    }

    static URI requireUri(String uri, String what) {
        URI parsed = URI.create(uri);
        requireHost(parsed.getHost(), what);
        return parsed;
    }
}
