package org.commcare.formplayer.web.client;

import org.commcare.formplayer.util.Constants;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.restclient.RestTemplateBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestTemplate;

import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.time.Duration;

import lombok.extern.apachecommons.CommonsLog;

@Configuration
@CommonsLog
public class RestTemplateConfig {

    public static String MODE_REPLACE_HOST = "replace-host";

    @Value("${formplayer.externalRequestMode}")
    private String externalRequestMode;

    @Value("${commcarehq.host}")
    private String commcareHost;

    public RestTemplateConfig() {
    }

    /**
     * Constructor for tests
     *
     * @param externalRequestMode
     */
    public RestTemplateConfig(String commcareHost, String externalRequestMode) {
        this.commcareHost = commcareHost;
        this.externalRequestMode = externalRequestMode;
    }

    @Bean
    public RestTemplate restTemplate(RestTemplateBuilder builder) throws URISyntaxException {
        builder = builder
                .connectTimeout(Duration.ofMillis(Constants.CONNECT_TIMEOUT))
                .readTimeout(Duration.ofMillis(Constants.READ_TIMEOUT))
                // Spring Framework 7 dropped OkHttp support. Stay on HTTP/1.1, as OkHttp did for
                // plain-http HQ URLs, rather than have the JDK client attempt an h2c upgrade.
                .requestFactoryBuilder(ClientHttpRequestFactoryBuilder.jdk()
                        .withHttpClientCustomizer(client -> client.version(HttpClient.Version.HTTP_1_1)));

        CommcareHostMatcher commcareHostMatcher = new CommcareHostMatcher(commcareHost);
        if (externalRequestMode.equals(MODE_REPLACE_HOST)) {
            log.warn(String.format("RestTemplate configured in '%s' mode", externalRequestMode));
            builder = builder.additionalInterceptors(new RewriteHostRequestInterceptor(commcareHostMatcher));
        }
        // Added last so that it sees the request's final destination
        builder = builder.additionalInterceptors(new HqCredentialGuardInterceptor(commcareHostMatcher));
        return builder.build();
    }
}
