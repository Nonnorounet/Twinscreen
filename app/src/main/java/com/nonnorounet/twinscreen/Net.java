package com.nonnorounet.twinscreen;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.RouteInfo;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Handler;
import android.os.Looper;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;

final class Net {
    private Net() {}

    private static final String[] SKIP = {"rmnet", "ccmni", "v4-", "clat", "dummy", "tun", "ifb", "lo", "seth", "pdp"};

    /** Local IPv4 addresses on Wi-Fi / hotspot interfaces (mobile-data addresses are hidden). */
    static List<String> localIps() {
        ArrayList<String> r = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                String name = ni.getName() == null ? "" : ni.getName();
                boolean skip = false;
                for (String s : SKIP) if (name.startsWith(s)) { skip = true; break; }
                if (skip) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && !a.isLoopbackAddress()) r.add(a.getHostAddress());
                }
            }
        } catch (Exception ignored) {
        }
        return r;
    }

    /** When the tablet is on the phone's hotspot, the phone is the Wi-Fi gateway. */
    static String gateway(Context c) {
        try {
            ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
            Network n = cm.getActiveNetwork();
            if (n == null) return null;
            LinkProperties lp = cm.getLinkProperties(n);
            if (lp == null) return null;
            for (RouteInfo r : lp.getRoutes()) {
                if (r.isDefaultRoute() && r.getGateway() instanceof Inet4Address) {
                    return r.getGateway().getHostAddress();
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /** Finds phones advertising Twinscreen on the local network. */
    static final class Discovery {
        interface Cb { void onChanged(); }

        final LinkedHashMap<String, String> found = new LinkedHashMap<>();
        private final NsdManager nsd;
        private final Cb cb;
        private final Handler main = new Handler(Looper.getMainLooper());
        private final ArrayDeque<NsdServiceInfo> queue = new ArrayDeque<>();
        private boolean resolving;
        private NsdManager.DiscoveryListener dl;

        Discovery(Context c, Cb cb) {
            this.nsd = c.getSystemService(NsdManager.class);
            this.cb = cb;
        }

        void start() {
            if (dl != null) return;
            dl = new NsdManager.DiscoveryListener() {
                @Override public void onStartDiscoveryFailed(String t, int e) { }
                @Override public void onStopDiscoveryFailed(String t, int e) { }
                @Override public void onDiscoveryStarted(String t) { }
                @Override public void onDiscoveryStopped(String t) { }
                @Override public void onServiceFound(NsdServiceInfo info) {
                    main.post(() -> { queue.add(info); next(); });
                }
                @Override public void onServiceLost(NsdServiceInfo info) {
                    main.post(() -> { if (found.remove(info.getServiceName()) != null) cb.onChanged(); });
                }
            };
            try {
                nsd.discoverServices(Proto.NSD_TYPE, NsdManager.PROTOCOL_DNS_SD, dl);
            } catch (Exception e) {
                dl = null;
            }
        }

        @SuppressWarnings("deprecation")
        private void next() {
            if (resolving || queue.isEmpty() || dl == null) return;
            resolving = true;
            NsdServiceInfo info = queue.poll();
            try {
                nsd.resolveService(info, new NsdManager.ResolveListener() {
                    @Override public void onResolveFailed(NsdServiceInfo si, int e) {
                        main.post(() -> { resolving = false; next(); });
                    }
                    @Override public void onServiceResolved(NsdServiceInfo si) {
                        main.post(() -> {
                            resolving = false;
                            InetAddress h = si.getHost();
                            if (h instanceof Inet4Address) {
                                found.put(si.getServiceName(), h.getHostAddress());
                                cb.onChanged();
                            }
                            next();
                        });
                    }
                });
            } catch (Exception e) {
                resolving = false;
            }
        }

        void stop() {
            if (dl == null) return;
            try { nsd.stopServiceDiscovery(dl); } catch (Exception ignored) { }
            dl = null;
            queue.clear();
            resolving = false;
        }
    }
}
