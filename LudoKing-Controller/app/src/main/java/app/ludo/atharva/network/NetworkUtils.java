package app.ludo.atharva.network;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Network discovery utilities.
 */
public final class NetworkUtils {
    private NetworkUtils() {}

    public static String getLocalIpAddress() {
        String bestWifiOrLan = null;
        String bestSiteLocal = null;
        String bestFallback = null;
        try {
            List<NetworkInterface> interfaces = Collections.list(NetworkInterface.getNetworkInterfaces());
            for (NetworkInterface intf : interfaces) {
                if (intf.isLoopback() || !intf.isUp()) continue;
                String name = intf.getName() != null ? intf.getName().toLowerCase(Locale.ROOT) : "";
                if (isIgnoredInterface(name)) continue;

                boolean isWifiOrAp = name.startsWith("wlan")
                        || name.startsWith("ap")
                        || name.startsWith("swlan")
                        || name.startsWith("eth");

                List<InetAddress> addrs = Collections.list(intf.getInetAddresses());
                for (InetAddress addr : addrs) {
                    if (addr.isLoopbackAddress() || addr.isLinkLocalAddress() || !(addr instanceof Inet4Address)) {
                        continue;
                    }
                    String ip = addr.getHostAddress();
                    if (ip == null || ip.startsWith("127.") || ip.startsWith("169.254.") || ip.startsWith("192.0.0.")) {
                        continue;
                    }
                    if (isWifiOrAp && addr.isSiteLocalAddress()) {
                        if (bestWifiOrLan == null) bestWifiOrLan = ip;
                    } else if (addr.isSiteLocalAddress()) {
                        if (bestSiteLocal == null) bestSiteLocal = ip;
                    } else if (bestFallback == null) {
                        bestFallback = ip;
                    }
                }
            }
        } catch (Exception ignored) {}

        if (bestWifiOrLan != null) return bestWifiOrLan;
        if (bestSiteLocal != null) return bestSiteLocal;
        if (bestFallback != null) return bestFallback;
        return "127.0.0.1";
    }

    private static boolean isIgnoredInterface(String name) {
        return name.startsWith("rmnet")
                || name.startsWith("ccmni")
                || name.startsWith("tun")
                || name.startsWith("tap")
                || name.startsWith("ppp")
                || name.startsWith("dummy")
                || name.startsWith("v4-")
                || name.startsWith("clat")
                || name.startsWith("p2p");
    }
}
