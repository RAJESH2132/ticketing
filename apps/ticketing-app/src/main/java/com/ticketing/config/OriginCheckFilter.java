package com.ticketing.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import org.springframework.http.HttpHeaders;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

/** Cookie endpoints only accept requests from our own frontend (SPEC 7.4). */
final class OriginCheckFilter extends OncePerRequestFilter {
  private final RequestMatcher protectedRequests;
  private final Set<String> allowedOrigins;

  OriginCheckFilter(RequestMatcher protectedRequests, List<String> allowedOrigins) {
    this.protectedRequests = protectedRequests;
    this.allowedOrigins = Set.copyOf(allowedOrigins);
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    if (protectedRequests.matches(request)) {
      String origin = request.getHeader(HttpHeaders.ORIGIN);
      if (origin == null || !allowedOrigins.contains(origin)) {
        response.sendError(HttpServletResponse.SC_FORBIDDEN, "Origin not allowed");
        return;
      }
    }
    chain.doFilter(request, response);
  }
}
