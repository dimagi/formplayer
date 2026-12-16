package org.commcare.formplayer.tests;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.commcare.formplayer.auth.PublicSessionCredential;
import org.commcare.formplayer.auth.UserDomainPreAuthPrincipal;
import org.commcare.formplayer.beans.auth.HqUserDetailsBean;
import org.commcare.formplayer.exceptions.SessionAuthDeniedException;
import org.commcare.formplayer.exceptions.SessionAuthUnavailableException;
import org.commcare.formplayer.repo.FormDefinitionRepo;
import org.commcare.formplayer.repo.FormSessionRepo;
import org.commcare.formplayer.repo.MediaMetaDataRepo;
import org.commcare.formplayer.repo.MenuSessionRepo;
import org.commcare.formplayer.repo.VirtualDataInstanceRepo;
import org.commcare.formplayer.services.HqUserDetailsService;
import org.commcare.formplayer.services.RestoreFactory;
import org.commcare.formplayer.util.Constants;
import org.commcare.formplayer.web.client.WebClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.client.AutoConfigureMockRestServiceServer;
import org.springframework.boot.test.autoconfigure.web.client.AutoConfigureWebClient;
import org.springframework.boot.test.autoconfigure.web.client.RestClientTest;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@SpringBootTest
@AutoConfigureMockRestServiceServer
@TestPropertySource(properties = {
        "commcarehq.host=" + HqUserDetailsServiceTests.HQ_HOST,
        "commcarehq.formplayerAuthKey=secretkey"
})
public class HqUserDetailsServiceTests {

    static final String HQ_HOST = "http://localhost:8000";

    // mock this so we don't need to configure a DB
    @MockBean
    public FormSessionRepo formSessionRepo;

    // mock this so we don't need to configure a DB
    @MockBean
    public FormDefinitionRepo formDefinitionRepo;

    // mock this so we don't need to configure a DB
    @MockBean
    public MenuSessionRepo menuSessionRepo;

    // mock this so we don't need to configure a DB
    @MockBean
    public VirtualDataInstanceRepo virtualDataInstanceRepo;

    // mock this so we don't need to configure a DB
    @MockBean
    public MediaMetaDataRepo mediaMetaDataRepo;

    @MockBean
    public RestoreFactory RestoreFactory;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private HqUserDetailsService service;

    @Autowired
    private MockRestServiceServer server;

    private static final String DETAILS_JSON = "{" +
            "\"domains\":[\"domain\"]," +
            "\"djangoUserId\":1," +
            "\"username\":\"user@domain.commcarehq.org\"," +
            "\"authToken\":\"authToke\"," +
            "\"superUser\":false" +
            "}";

    @BeforeEach
    public void setUp() throws Exception {
        this.server.reset();
    }

    @AfterEach
    public void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    private static void setCurrentRequest(MockHttpServletRequest request) {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    /**
     * HQ evaluates IP access controls against the Web Apps client's IP, so the session
     * details request must carry it.
     */
    @Test
    public void getUserDetails_forwardsClientIpToHq() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-FORWARDED-FOR", "203.0.113.7");
        setCurrentRequest(request);

        this.server.expect(requestTo(HQ_HOST + Constants.SESSION_DETAILS_VIEW))
                .andExpect(header("X-CommCareHQ-Origin-IP", "203.0.113.7"))
                .andRespond(withSuccess(DETAILS_JSON, MediaType.APPLICATION_JSON));

        this.service.getUserDetails("domain", "123abc");
        this.server.verify();
    }

    @Test
    public void getUserDetails_withoutCurrentRequest_sendsNoOriginIp() {
        // @SpringBootTest binds a mock request to the test thread; detach it
        RequestContextHolder.resetRequestAttributes();
        this.server.expect(requestTo(HQ_HOST + Constants.SESSION_DETAILS_VIEW))
                .andExpect(headerDoesNotExist("X-CommCareHQ-Origin-IP"))
                .andRespond(withSuccess(DETAILS_JSON, MediaType.APPLICATION_JSON));

        this.service.getUserDetails("domain", "123abc");
        this.server.verify();
    }

    /**
     * A 403 from HQ is a denial with a reason (for example IP access controls), distinct from
     * the 404 that means the session is unavailable.
     */
    @Test
    public void getUserDetails_forbidden_throwsSessionAuthDeniedWithReason() {
        this.server.expect(requestTo(HQ_HOST + Constants.SESSION_DETAILS_VIEW))
                .andRespond(withStatus(HttpStatus.FORBIDDEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"reason\": \"ip_access_denied\"}"));

        SessionAuthDeniedException e = assertThrows(SessionAuthDeniedException.class, () -> {
            this.service.getUserDetails("domain", "123abc");
        });
        assertThat(e.getReason()).isEqualTo("ip_access_denied");
    }

    @Test
    public void getUserDetails_forbiddenWithoutReason_throwsSessionAuthDenied() {
        this.server.expect(requestTo(HQ_HOST + Constants.SESSION_DETAILS_VIEW))
                .andRespond(withStatus(HttpStatus.FORBIDDEN));

        SessionAuthDeniedException e = assertThrows(SessionAuthDeniedException.class, () -> {
            this.service.getUserDetails("domain", "123abc");
        });
        assertThat(e.getReason()).isEqualTo(SessionAuthDeniedException.REASON_UNKNOWN);
    }

    /**
     * The denial reason must reach the auth filter, so it is not collapsed into the generic
     * {@link UsernameNotFoundException}.
     */
    @Test
    public void loadUserDetails_forbidden_propagatesSessionAuthDenied() {
        this.server.expect(requestTo(HQ_HOST + Constants.SESSION_DETAILS_VIEW))
                .andRespond(withStatus(HttpStatus.FORBIDDEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"reason\": \"ip_access_denied\"}"));

        UserDomainPreAuthPrincipal principal = new UserDomainPreAuthPrincipal("user", "domain");
        PreAuthenticatedAuthenticationToken token = new PreAuthenticatedAuthenticationToken(
                principal, "123abc");

        SessionAuthDeniedException e = assertThrows(SessionAuthDeniedException.class,
                () -> this.service.loadUserDetails(token));
        assertThat(e.getReason()).isEqualTo("ip_access_denied");
    }

    @Test
    public void whenCallingGetUserDetails_thenClientMakesCorrectCall()
            throws Exception {
        String detailsString = "{" +
                "\"domains\":[\"domain\"]," +
                "\"djangoUserId\":1," +
                "\"username\":\"user@domain.commcarehq.org\"," +
                "\"authToken\":\"authToke\"," +
                "\"superUser\":false," +
                "\"permissions\":[\"edit_data\"]" +
                "}";

        this.server.expect(requestTo(HQ_HOST + Constants.SESSION_DETAILS_VIEW))
                .andExpect(jsonPath("$.sessionId").value("123abc"))
                // HMAC of {"domain":"domain","sessionId":"123abc"}; Jackson 2.18+ orders the
                // properties by HqSessionKeyBean's constructor
                .andExpect(header("X-MAC-DIGEST", "u18K1/6DOEYHX2C6MJcC6lereZzEtNAHhdU0XOU1yms="))
                .andExpect(jsonPath("$.domain").value("domain"))
                .andRespond(withSuccess(detailsString, MediaType.APPLICATION_JSON));

        HqUserDetailsBean details = this.service.getUserDetails("domain", "123abc");

        assertThat(details.getUsername()).isEqualTo("user@domain.commcarehq.org");
        assertThat(details.getDomains()).isEqualTo(new String[]{"domain"});
        assertThat(details.getPermissions()).containsExactly("edit_data");
    }

    @Test
    public void noSession() {
        this.server.expect(requestTo(HQ_HOST + Constants.SESSION_DETAILS_VIEW))
                .andExpect(jsonPath("$.sessionId").value("invalid"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThrows(SessionAuthUnavailableException.class, () -> {
            this.service.getUserDetails("domain", "invalid");
        });
    }

    @Test
    public void whenCallingGetPublicUserDetails_thenClientSendsPublicSessionKey()
            throws Exception {
        String detailsString = "{" +
                "\"domains\":[\"domain\"]," +
                "\"djangoUserId\":null," +
                "\"username\":\"public@domain\"," +
                "\"authToken\":\"pub-key\"," +
                "\"superUser\":false," +
                "\"public\":true" +
                "}";

        this.server.expect(requestTo(HQ_HOST + Constants.SESSION_DETAILS_VIEW))
                .andExpect(jsonPath("$.publicSessionKey").value("pub-key"))
                .andExpect(jsonPath("$.sessionId").doesNotExist())
                .andExpect(jsonPath("$.domain").value("domain"))
                .andRespond(withSuccess(detailsString, MediaType.APPLICATION_JSON));

        HqUserDetailsBean details = this.service.getPublicUserDetails("domain", "pub-key");

        assertThat(details.getUsername()).isEqualTo("public@domain");
        assertThat(details.getDomains()).isEqualTo(new String[]{"domain"});
        assertThat(details.isPublicSession()).isTrue();
    }

    @Test
    public void loadUserDetails_withPublicCredential_routesToPublicSessionKey()
            throws Exception {
        String detailsString = "{" +
                "\"domains\":[\"domain\"]," +
                "\"djangoUserId\":null," +
                "\"username\":\"citrus\"," +
                "\"authToken\":\"pub-key\"," +
                "\"superUser\":false," +
                "\"public\":true" +
                "}";

        this.server.expect(requestTo(HQ_HOST + Constants.SESSION_DETAILS_VIEW))
                .andExpect(jsonPath("$.publicSessionKey").value("pub-key"))
                .andExpect(jsonPath("$.sessionId").doesNotExist())
                .andRespond(withSuccess(detailsString, MediaType.APPLICATION_JSON));

        UserDomainPreAuthPrincipal principal = new UserDomainPreAuthPrincipal("citrus", "domain");
        PreAuthenticatedAuthenticationToken token = new PreAuthenticatedAuthenticationToken(
                principal, new PublicSessionCredential("pub-key"));

        UserDetails details = this.service.loadUserDetails(token);
        assertThat(details.getUsername()).isEqualTo("citrus");
    }

    @Test
    public void loadUserDetails_publicSession_rejectsMismatchedUsername()
            throws Exception {
        String detailsString = "{" +
                "\"domains\":[\"domain\"]," +
                "\"username\":\"public_abc123@domain\"," +
                "\"authToken\":\"pub-key\"," +
                "\"superUser\":false," +
                "\"public\":true" +
                "}";

        this.server.expect(requestTo(HQ_HOST + Constants.SESSION_DETAILS_VIEW))
                .andRespond(withSuccess(detailsString, MediaType.APPLICATION_JSON));

        UserDomainPreAuthPrincipal principal = new UserDomainPreAuthPrincipal("someone-else", "domain");
        PreAuthenticatedAuthenticationToken token = new PreAuthenticatedAuthenticationToken(
                principal, new PublicSessionCredential("pub-key"));

        assertThrows(UsernameNotFoundException.class, () -> this.service.loadUserDetails(token));
    }

    @Test
    public void loadUserDetails_publicSessionWithoutSessionKey_failsAuthentication()
            throws Exception {
        String detailsString = "{" +
                "\"domains\":[\"domain\"]," +
                "\"username\":\"public_abc123@domain\"," +
                "\"superUser\":false," +
                "\"public\":true" +
                "}";

        this.server.expect(requestTo(HQ_HOST + Constants.SESSION_DETAILS_VIEW))
                .andRespond(withSuccess(detailsString, MediaType.APPLICATION_JSON));

        UserDomainPreAuthPrincipal principal = new UserDomainPreAuthPrincipal("public_abc123@domain", "domain");
        PreAuthenticatedAuthenticationToken token = new PreAuthenticatedAuthenticationToken(
                principal, new PublicSessionCredential("pub-key"));

        assertThrows(UsernameNotFoundException.class, () -> this.service.loadUserDetails(token));
    }
}
