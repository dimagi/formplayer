package org.commcare.formplayer.web.client;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.support.HttpRequestWrapper;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import lombok.extern.apachecommons.CommonsLog;

/**
 * Keeps HQ credentials on requests to the configured CommCare HQ host only.
 *
 * Request URLs can come from the app or form being run (the profile's PostURL, form send
 * callouts, remote request URLs). Requests to any other host keep only the headers in
 * {@link #ALLOWED_HEADERS}, which drops the user's session cookie and headers, HMAC digests,
 * origin tokens and other HQ-only headers. The request is still sent.
 *
 * Must run after {@link RewriteHostRequestInterceptor}, so that it judges the final destination.
 */
@CommonsLog
public class HqCredentialGuardInterceptor implements ClientHttpRequestInterceptor {

    static final Set<String> ALLOWED_HEADERS = caseInsensitiveSet(List.of(
            HttpHeaders.ACCEPT,
            HttpHeaders.ACCEPT_CHARSET,
            HttpHeaders.ACCEPT_ENCODING,
            HttpHeaders.CONTENT_LENGTH,
            HttpHeaders.CONTENT_TYPE,
            HttpHeaders.USER_AGENT,
            "X-OpenRosa-Version"
    ));

    private final CommcareHostMatcher commcareHostMatcher;

    HqCredentialGuardInterceptor(CommcareHostMatcher commcareHostMatcher) {
        this.commcareHostMatcher = commcareHostMatcher;
    }

    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body,
            ClientHttpRequestExecution execution) throws IOException {
        URI uri = request.getURI();
        if (!commcareHostMatcher.matches(uri)) {
            log.warn(String.format(
                    "HTTP request to '%s://%s' is not to the CommCare HQ host; sending it without HQ headers",
                    uri.getScheme(), uri.getRawAuthority()));
            request = new FilteredHeadersHttpRequest(request);
        }
        return execution.execute(request, body);
    }

    private static Set<String> caseInsensitiveSet(List<String> values) {
        Set<String> set = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        set.addAll(values);
        return set;
    }

    private static class FilteredHeadersHttpRequest extends HttpRequestWrapper {

        private final HttpHeaders headers = new HttpHeaders();

        FilteredHeadersHttpRequest(HttpRequest request) {
            super(request);
            request.getHeaders().forEach((name, values) -> {
                if (ALLOWED_HEADERS.contains(name)) {
                    headers.addAll(name, values);
                }
            });
        }

        @Override
        public HttpHeaders getHeaders() {
            return headers;
        }
    }
}
