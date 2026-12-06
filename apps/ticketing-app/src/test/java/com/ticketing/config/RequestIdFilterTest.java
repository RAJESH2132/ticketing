package com.ticketing.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.servlet.FilterChain;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** Plain unit tests: no Spring context, fake request/response objects from spring-test. */
class RequestIdFilterTest {

  private final RequestIdFilter filter = new RequestIdFilter();
  private final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/anything");
  private final MockHttpServletResponse response = new MockHttpServletResponse();

  /** The "rest of the app": remembers which request ID was in the MDC while it ran. */
  private final AtomicReference<String> idSeenByApp = new AtomicReference<>();

  private final FilterChain app = (req, res) -> idSeenByApp.set(MDC.get(RequestIdFilter.MDC_KEY));

  @Test
  void should_generateNewRequestId_when_headerIsMissing() throws Exception {
    filter.doFilter(request, response, app);

    String returned = response.getHeader(RequestIdFilter.HEADER);
    assertThat(returned).isNotBlank();
    assertThat(idSeenByApp.get()).isEqualTo(returned);
  }

  @Test
  void should_reuseIncomingRequestId_when_headerIsValid() throws Exception {
    request.addHeader(RequestIdFilter.HEADER, "checkout-7f3a9c");

    filter.doFilter(request, response, app);

    assertThat(idSeenByApp.get()).isEqualTo("checkout-7f3a9c");
    assertThat(response.getHeader(RequestIdFilter.HEADER)).isEqualTo("checkout-7f3a9c");
  }

  @Test
  void should_replaceRequestId_when_incomingValueIsUnsafe() throws Exception {
    request.addHeader(RequestIdFilter.HEADER, "abc\nFAKE LOG LINE level=ERROR");

    filter.doFilter(request, response, app);

    assertThat(idSeenByApp.get()).isNotBlank().doesNotContain("\n", "FAKE");
  }

  @Test
  void should_clearMdc_when_requestFinishes() throws Exception {
    filter.doFilter(request, response, app);

    assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull();
  }

  @Test
  void should_clearMdc_when_appThrows() {
    FilterChain failingApp =
        (req, res) -> {
          throw new IllegalStateException("boom");
        };

    assertThatThrownBy(() -> filter.doFilter(request, response, failingApp))
        .isInstanceOf(IllegalStateException.class);
    assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull();
  }
}
