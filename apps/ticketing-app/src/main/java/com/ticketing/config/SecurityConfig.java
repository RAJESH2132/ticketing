package com.ticketing.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

@Configuration(proxyBeanMethods = false)
@EnableMethodSecurity // without it @PreAuthorize is silently ignored.
class SecurityConfig {

  /** The only endpoints authenticated by a cookie: they need CSRF (SPEC 7.4). */
  private static final RequestMatcher COOKIE_ENDPOINTS_MATCHER =
      new OrRequestMatcher(
          PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/v1/auth/refresh"),
          PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/v1/auth/logout"));

  /**
   * Social login only (P1-T2, ADR-006): the OAuth2/OIDC dance needs a short server session for
   * state, nonce and the PKCE verifier. Checked FIRST; everything else falls to the API chain.
   */
  @Bean
  @Order(1)
  SecurityFilterChain socialLoginChain(
      HttpSecurity http,
      AuthenticationSuccessHandler socialLoginSuccessHandler,
      AuthenticationFailureHandler socialLoginFailureHandler)
      throws Exception {
    http.securityMatcher("/oauth2/**", "/login/oauth2/**")
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED))
        .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
        .oauth2Login(oauth2 ->
            oauth2
                .successHandler(socialLoginSuccessHandler)
                .failureHandler(socialLoginFailureHandler));
    return http.build();
  }

  @Bean
  @Order(2)
  SecurityFilterChain securityFilterChain(HttpSecurity http, SecurityProperties security)
      throws Exception {
    http.csrf(csrf -> csrf.spa().requireCsrfProtectionMatcher(COOKIE_ENDPOINTS_MATCHER))
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(auth ->
            auth.requestMatchers(
                    HttpMethod.POST,
                    "/api/v1/auth/register",
                    "/api/v1/auth/login",
                    "/api/v1/auth/refresh",
                    "/api/v1/auth/logout")
                .permitAll()
                .requestMatchers(
                    HttpMethod.GET,
                    "/api/v1/venues",
                    "/api/v1/events") // public catalog: anyone reads
                .permitAll()
                .requestMatchers(
                    HttpMethod.GET,
                    "/api/v1/events/*", // public event detail (ADR-013)
                    "/api/v1/events/*/shows", // its shows (ADR-016)
                    "/api/v1/shows/*/seats") // seat map of a show (ADR-017)
                .permitAll()
                .requestMatchers(
                    "/actuator/health",
                    "/.well-known/jwks.json",
                    "/error",
                    "/swagger-ui.html",
                    "/swagger-ui/**",
                    "/v3/api-docs/**")
                .permitAll()
                .anyRequest()
                .authenticated())
        .oauth2ResourceServer(oauth2 -> oauth2.jwt(Customizer.withDefaults()))
        .addFilterBefore(
            new OriginCheckFilter(COOKIE_ENDPOINTS_MATCHER, security.corsAllowedOrigins()),
            CsrfFilter.class);

    return http.build();
  }

  /**
   * Token claim "roles": ["ADMIN"] → Spring authority ROLE_ADMIN, which hasRole('ADMIN') checks.
   */
  @Bean
  JwtAuthenticationConverter jwtAuthenticationConverter() {
    JwtGrantedAuthoritiesConverter authorities = new JwtGrantedAuthoritiesConverter();
    authorities.setAuthoritiesClaimName("roles"); // which claim to read
    authorities.setAuthorityPrefix("ROLE_"); // what to put in front of each value
    JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
    converter.setJwtGrantedAuthoritiesConverter(authorities);
    return converter;
  }
}
