package net.pagecurrent.reader;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.URI;

public final class PlatformProxy {
    private PlatformProxy() {}

    public static String forHttps(String url) throws IOException {
        ProxySelector selector = ProxySelector.getDefault();
        if (selector == null) return "";
        for (Proxy proxy : selector.select(URI.create(url))) {
            if (proxy.type() == Proxy.Type.DIRECT) return "";
            if (proxy.type() == Proxy.Type.HTTP && proxy.address() instanceof InetSocketAddress address) {
                String host = address.getHostString();
                if (host.contains(":") && !host.startsWith("[")) host = "[" + host + "]";
                return "http://" + host + ":" + address.getPort();
            }
        }
        throw new IOException("No supported Android proxy route");
    }
}
