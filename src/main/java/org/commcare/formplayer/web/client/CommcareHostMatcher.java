package org.commcare.formplayer.web.client;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

/**
 * The configured CommCare HQ host, and whether a request URI is addressed to it.
 *
 * Compares the parsed scheme, host and port rather than string prefixes, so that hosts such as
 * {@code hq.example.com.attacker.example.org} or {@code hq.example.com@attacker.example.org} do
 * not match {@code hq.example.com}.
 */
class CommcareHostMatcher {

    private final URI uri;

    CommcareHostMatcher(String commcareHost) throws URISyntaxException {
        this.uri = new URI(commcareHost);
    }

    URI getUri() {
        return uri;
    }

    boolean matches(URI other) {
        return uri.getScheme() != null
                && uri.getHost() != null
                && other.getRawUserInfo() == null
                && uri.getScheme().equalsIgnoreCase(other.getScheme())
                && uri.getHost().equalsIgnoreCase(other.getHost())
                && effectivePort(uri) == effectivePort(other);
    }

    private static int effectivePort(URI uri) {
        if (uri.getPort() != -1) {
            return uri.getPort();
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        switch (scheme) {
            case "https":
                return 443;
            case "http":
                return 80;
            default:
                return -1;
        }
    }
}
