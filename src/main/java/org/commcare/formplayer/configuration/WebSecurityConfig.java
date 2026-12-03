package org.commcare.formplayer.configuration;

import static org.springframework.security.authorization.AuthorityAuthorizationManager.hasAuthority;

import org.commcare.formplayer.auth.CommCareSessionAuthFilter;
import org.commcare.formplayer.auth.HmacAuthFilter;
import org.commcare.formplayer.auth.SessionAuthFailureHandler;
import org.commcare.formplayer.beans.auth.HqUserDetailsBean;
import org.commcare.formplayer.services.FormSessionService;
import org.commcare.formplayer.services.HqUserDetailsService;
import org.commcare.formplayer.util.Constants;
import org.jetbrains.annotations.NotNull;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authorization.AuthenticatedAuthorizationManager;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.authorization.AuthorizationResult;
import org.springframework.security.core.Authentication;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.RequestCacheConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationProvider;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestHeaderRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.util.Arrays;

@Configuration
public class WebSecurityConfig {
    @Autowired
    private HqUserDetailsService userDetailsService;

    @Autowired
    private FormSessionService formSessionService;

    @Value("${commcarehq.formplayerAuthKey}")
    private String formplayerAuthKey;

    @Value("${formplayer.allowDoubleSlash:true}")
    private boolean allowDoubleSlash;

    // The only routes a public web apps session may reach: get_endpoint to enter its locked form,
    // plus every in-form action (endpoints that operate on an already-established form session).
    // Every other route is denied (default-deny).
    private static final String[] PUBLIC_SESSION_ALLOWED_URLS = {
            Constants.URL_GET_ENDPOINT,
            Constants.URL_ANSWER_QUESTION,
            Constants.URL_ANSWER_MEDIA_QUESTION,
            Constants.URL_CLEAR_ANSWER,
            Constants.URL_NEW_REPEAT,
            Constants.URL_DELETE_REPEAT,
            Constants.URL_NEXT_INDEX,
            Constants.URL_NEXT,
            Constants.URL_PREV_INDEX,
            Constants.URL_CURRENT,
            Constants.URL_CHANGE_LANGUAGE,
            Constants.URL_GET_INSTANCE,
            Constants.URL_SUBMIT_FORM,
    };

    private final RequestMatcher allowedForPublicSession = new OrRequestMatcher(
            Arrays.stream(PUBLIC_SESSION_ALLOWED_URLS)
                    .map(url -> PathPatternRequestMatcher.withDefaults().matcher("/" + url))
                    .toArray(RequestMatcher[]::new));

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        disableDefaults(http);

        http.authorizeHttpRequests(auth -> auth
                // no auth required for management endpoints
                // (these are bound to a separate HTTP port that is not publicly exposed)
                .requestMatchers(EndpointRequest.toAnyEndpoint()).permitAll()

                // not auth required
                .requestMatchers(PathPatternRequestMatcher.withDefaults().matcher("/serverup")).permitAll()
                .requestMatchers(PathPatternRequestMatcher.withDefaults().matcher("/favicon.ico")).permitAll()

                // validate form auth. Any route-specific rule added before anyRequest must be
                // wrapped in restrictPublicSession, or a public session bypasses the allowlist here.
                .requestMatchers(PathPatternRequestMatcher.withDefaults().matcher("/validate_form")).access(
                        restrictPublicSession(getFormValidationAuthManager()))

                // full auth required for all other requests; a public web apps session is
                // further restricted to its allowlisted routes (default-deny)
                .anyRequest().access(
                        restrictPublicSession(AuthenticatedAuthorizationManager.authenticated()))
        );

        // Configure the authentication manager with a provider that will use the
        // ``HQUserDetailsService`` to authenticate the user
        ProviderManager authenticationManager = getAuthManager();
        http.authenticationManager(authenticationManager);

        // configure auth filters
        SessionAuthFailureHandler sessionAuthFailureHandler = new SessionAuthFailureHandler();
        http.addFilterAt(getHmacAuthFilter(), UsernamePasswordAuthenticationFilter.class);
        http.addFilterAfter(getSessionAuthFilter(authenticationManager, sessionAuthFailureHandler),
                HmacAuthFilter.class);
        // say why a session was not authenticated instead of Spring's bare 403
        http.exceptionHandling(it -> it.authenticationEntryPoint(sessionAuthFailureHandler));

        // By setting the csrfRequestAttributeName to null, the CsrfToken must first be loaded to determine what
        // attribute name to use. This causes the CsrfToken to be loaded on every request.
        CsrfTokenRequestAttributeHandler requestHandler = new CsrfTokenRequestAttributeHandler();
        requestHandler.setCsrfRequestAttributeName(null);

        http.csrf(it -> it
                .csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
                .ignoringRequestMatchers(new RequestHeaderRequestMatcher(Constants.HMAC_HEADER))
                .csrfTokenRequestHandler(requestHandler)
        );
        http.cors(Customizer.withDefaults());
        return http.build();
    }

    @NotNull
    private ProviderManager getAuthManager() {
        PreAuthenticatedAuthenticationProvider provider = new PreAuthenticatedAuthenticationProvider();
        provider.setPreAuthenticatedUserDetailsService(userDetailsService);
        return new ProviderManager(provider);
    }

    /**
     * @return AuthroizationManager to authenticate 'validate_form' requests. These requests
     *         have relaxed auth requirements of either an authenticated user or
     *         any user with the 'COMMCARE' authority (this gets set by HMAC auth).
     */
    private AuthorizationManager<RequestAuthorizationContext> getFormValidationAuthManager() {
        // "isAuthenticated() or hasAuthority('COMMCARE')"
        return (authentication, request) -> {
            AuthenticatedAuthorizationManager<Object> isAuthed = AuthenticatedAuthorizationManager.authenticated();
            AuthorizationResult authDecision = isAuthed.authorize(authentication, request);
            if (authDecision.isGranted()) {
                return authDecision;
            }
            return hasAuthority(Constants.AUTHORITY_COMMCARE).authorize(authentication, request);

        };
    }

    /**
     * Wraps an {@link AuthorizationManager} with the public web apps session route allowlist: a
     * public session may reach only urls in {@code PUBLIC_SESSION_ALLOWED_URLS}; on every other
     * route it is denied (default-deny), regardless of what {@code inner} decides.
     * Non-public sessions get exactly {@code inner}'s decision.
     */
    private AuthorizationManager<RequestAuthorizationContext> restrictPublicSession(
            AuthorizationManager<RequestAuthorizationContext> inner) {
        return (authentication, context) -> {
            AuthorizationResult authDecision = inner.authorize(authentication, context);
            if (authDecision != null && authDecision.isGranted()
                    && isPublicSession(authentication.get())
                    && !allowedForPublicSession.matches(context.getRequest())) {
                return new AuthorizationDecision(false);
            }
            return authDecision;
        };
    }

    private boolean isPublicSession(Authentication authentication) {
        return authentication != null
                && authentication.getPrincipal() instanceof HqUserDetailsBean bean
                && bean.isPublicSession();
    }

    private HmacAuthFilter getHmacAuthFilter() {
        return HmacAuthFilter.builder()
                .hmacKey(formplayerAuthKey)
                .formSessionService(formSessionService)
                .build();
    }

    private void disableDefaults(HttpSecurity http) throws Exception {
        http.sessionManagement((sessions) -> sessions
                .sessionCreationPolicy(SessionCreationPolicy.STATELESS)
        );
        http.requestCache(RequestCacheConfigurer::disable); // only needed for login workflow
        http.logout(AbstractHttpConfigurer::disable);
        http.formLogin(AbstractHttpConfigurer::disable);
        http.httpBasic(AbstractHttpConfigurer::disable);
    }

    public CommCareSessionAuthFilter getSessionAuthFilter(AuthenticationManager authenticationManager,
            SessionAuthFailureHandler failureHandler) throws Exception {
        CommCareSessionAuthFilter filter = new CommCareSessionAuthFilter();
        filter.setAuthenticationManager(authenticationManager);
        filter.setAuthenticationFailureHandler(failureHandler);
        filter.setRequiresAuthenticationRequestMatcher(new CommCareSessionAuthFilter.SessionAuthRequestMatcher());
        return filter;
    }
}
