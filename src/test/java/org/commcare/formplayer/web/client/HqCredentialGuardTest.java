package org.commcare.formplayer.web.client;

import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.RequestEntity;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseActions;
import org.springframework.web.client.RestTemplate;

import java.net.URI;
import java.net.URISyntaxException;

/**
 * HQ credentials must only ever be sent to the configured CommCare HQ host, whatever URL an
 * app or form supplies.
 */
public class HqCredentialGuardTest {

    private static final String HQ_HOST = "https://hq.example.com";

    private static final String[] CREDENTIAL_HEADERS = {
            "Cookie",
            "sessionid",
            "Authorization",
            "X-MAC-DIGEST",
            "CommCare-Public-Session",
            "X-CommCareHQ-Origin-Token",
            "X-CommCareHQ-Origin-IP",
            "X-CommCareHQ-LastSyncToken",
            "X-OpenRosa-DeviceId",
    };

    @ParameterizedTest
    @ValueSource(strings = {
            "https://hq.example.com/a/demo/receiver/1234/",
            "https://HQ.Example.com/a/demo/receiver/1234/",
            "https://hq.example.com:443/a/demo/receiver/1234/",
    })
    public void testCredentialsSentToHq(String url) throws URISyntaxException {
        RestTemplate restTemplate = getRestTemplate("");
        MockRestServiceServer server = MockRestServiceServer.createServer(restTemplate);
        ResponseActions expectation = server.expect(ExpectedCount.once(), requestTo(new URI(url)));
        for (String name : CREDENTIAL_HEADERS) {
            expectation = expectation.andExpect(header(name, "secret"));
        }
        expectation.andRespond(withSuccess("ok", MediaType.TEXT_PLAIN));

        post(restTemplate, url);
        server.verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "https://attacker.example.org/a/demo/receiver/1234/",
            "https://hq.example.com.attacker.example.org/a/demo/receiver/1234/",
            "https://hq.example.com@attacker.example.org/a/demo/receiver/1234/",
            "https://attacker.example.org/hq.example.com/a/demo/receiver/1234/",
            "http://hq.example.com/a/demo/receiver/1234/",
            "https://hq.example.com:8443/a/demo/receiver/1234/",
    })
    public void testCredentialsNotSentElsewhere(String url) throws URISyntaxException {
        RestTemplate restTemplate = getRestTemplate("");
        MockRestServiceServer server = MockRestServiceServer.createServer(restTemplate);
        ResponseActions expectation = server.expect(ExpectedCount.once(), requestTo(new URI(url)));
        for (String name : CREDENTIAL_HEADERS) {
            expectation = expectation.andExpect(headerDoesNotExist(name));
        }
        expectation
                .andExpect(header("X-OpenRosa-Version", "3.0"))
                .andExpect(header(HttpHeaders.CONTENT_TYPE, MediaType.TEXT_PLAIN_VALUE))
                .andRespond(withSuccess("ok", MediaType.TEXT_PLAIN));

        post(restTemplate, url);
        server.verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "https://attacker.example.org/a/demo/receiver/1234/",
            "https://hq.example.com.attacker.example.org/a/demo/receiver/1234/",
            "https://hq.example.com@attacker.example.org/a/demo/receiver/1234/",
    })
    public void testReplaceHostModeSendsCredentialsToHq(String url) throws URISyntaxException {
        RestTemplate restTemplate = getRestTemplate(RestTemplateConfig.MODE_REPLACE_HOST);
        MockRestServiceServer server = MockRestServiceServer.createServer(restTemplate);
        ResponseActions expectation = server.expect(ExpectedCount.once(),
                requestTo("https://hq.example.com/a/demo/receiver/1234/"));
        for (String name : CREDENTIAL_HEADERS) {
            expectation = expectation.andExpect(header(name, "secret"));
        }
        expectation.andRespond(withSuccess("ok", MediaType.TEXT_PLAIN));

        post(restTemplate, url);
        server.verify();
    }

    private RestTemplate getRestTemplate(String mode) throws URISyntaxException {
        return new RestTemplateConfig(HQ_HOST, mode).restTemplate(new RestTemplateBuilder());
    }

    private void post(RestTemplate restTemplate, String url) throws URISyntaxException {
        HttpHeaders headers = new HttpHeaders();
        for (String name : CREDENTIAL_HEADERS) {
            headers.add(name, "secret");
        }
        headers.add("X-OpenRosa-Version", "3.0");
        headers.setContentType(MediaType.TEXT_PLAIN);
        restTemplate.exchange(RequestEntity.post(new URI(url)).headers(headers).body("<form/>"), String.class);
    }
}
