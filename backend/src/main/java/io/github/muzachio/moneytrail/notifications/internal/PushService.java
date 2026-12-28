package io.github.muzachio.moneytrail.notifications.internal;

import java.net.URI;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/**
 * The push services of the browsers' makers. The app sends requests to the address a device was
 * registered with, so an address anywhere else is refused: a request could otherwise be made to leave
 * the app's own server for any place, its internal network included (SSRF).
 */
enum PushService {
    /** Chrome, and the browsers built on it that keep Google's service, such as Edge on Android. */
    GOOGLE("Google", "fcm.googleapis.com"),
    /** Safari and the apps on an iPhone's Home Screen. */
    APPLE("Apple", "push.apple.com"),
    /** Firefox. */
    MOZILLA("Mozilla", "push.services.mozilla.com"),
    /** Edge on Windows. */
    MICROSOFT("Microsoft", "notify.windows.com");

    private final String maker;
    private final String domain;

    PushService(String maker, String domain) {
        this.maker = maker;
        this.domain = domain;
    }

    /**
     * The service an address belongs to, if it is an HTTPS address of one of them. The host is the one
     * the request will go to, read by the same parser as the HTTP client's, so nothing around it (a user,
     * a port, a fragment) can pass for one.
     */
    static Optional<PushService> of(URI endpoint) {
        String host = endpoint.getHost();
        if (!"https".equals(endpoint.getScheme())
                || host == null
                || endpoint.getPort() != -1
                || endpoint.getRawUserInfo() != null
                || endpoint.getRawFragment() != null) {
            return Optional.empty();
        }
        String name = host.toLowerCase(Locale.ROOT);
        return Arrays.stream(values())
                .filter(service -> name.equals(service.domain) || name.endsWith("." + service.domain))
                .findFirst();
    }

    /** Whose service it is, which is all a log line says of an address. */
    static String makerOf(URI endpoint) {
        return of(endpoint).map(service -> service.maker).orElse("an unknown maker");
    }
}
