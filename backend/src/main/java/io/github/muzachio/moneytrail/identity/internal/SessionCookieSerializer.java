package io.github.muzachio.moneytrail.identity.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.session.web.http.DefaultCookieSerializer;

/**
 * Reads the session cookie of every request but the health check's, which is answered as if it had
 * none. The app asks for the health every 30 seconds, and loading the session each time would keep
 * Neon awake, renew the session of someone who is not using the app, and report a database problem
 * as an API that is down (#168). Done here, where the session id enters, because Spring itself asks
 * for the session at the end of every request (FrameworkServlet), not only this app's code.
 */
class SessionCookieSerializer extends DefaultCookieSerializer {

    static final String HEALTH_PATH = "/v1/health";

    @Override
    public List<String> readCookieValues(HttpServletRequest request) {
        return HEALTH_PATH.equals(request.getRequestURI()) ? List.of() : super.readCookieValues(request);
    }
}
