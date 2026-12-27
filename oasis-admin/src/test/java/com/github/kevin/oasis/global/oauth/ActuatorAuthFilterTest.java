package com.github.kevin.oasis.global.oauth;

import com.github.kevin.oasis.config.JwtProperties;
import com.github.kevin.oasis.config.MetricsProperties;
import com.github.kevin.oasis.utils.JwtTokenUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockFilterChain;

import static org.junit.jupiter.api.Assertions.*;

/**
 * actuator 暴露面回归：除健康探针外必须登录（Filter 层，覆盖 actuator 独立 HandlerMapping）。
 */
class ActuatorAuthFilterTest {

    private JwtTokenUtils jwtTokenUtils;
    private MetricsProperties metricsProperties;
    private ActuatorAuthFilter filter;

    @BeforeEach
    void setUp() {
        jwtTokenUtils = new JwtTokenUtils(new JwtProperties());
        jwtTokenUtils.init();
        metricsProperties = new MetricsProperties();
        filter = new ActuatorAuthFilter(jwtTokenUtils, metricsProperties);
    }

    private MockHttpServletRequest request(String uri) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setMethod("GET");
        request.setRequestURI(uri);
        return request;
    }

    @Test
    void anonymousMetricsRejectedWith401() throws Exception {
        for (String uri : new String[] {"/actuator/prometheus", "/actuator/metrics", "/actuator/info"}) {
            MockHttpServletResponse response = new MockHttpServletResponse();
            MockFilterChain chain = new MockFilterChain();
            filter.doFilter(request(uri), response, chain);
            assertEquals(401, response.getStatus(), uri);
            assertTrue(response.getContentAsString().contains("1001"), uri);
            assertNull(chain.getRequest(), uri + " must not reach downstream");
        }
    }

    @Test
    void healthProbesStayAnonymous() throws Exception {
        for (String uri : new String[] {"/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness"}) {
            MockHttpServletResponse response = new MockHttpServletResponse();
            MockFilterChain chain = new MockFilterChain();
            filter.doFilter(request(uri), response, chain);
            assertEquals(200, response.getStatus());
            assertNotNull(chain.getRequest(), uri + " must pass through");
        }
    }

    @Test
    void validTokenPasses() throws Exception {
        MockHttpServletRequest request = request("/actuator/prometheus");
        request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + jwtTokenUtils.generateToken("10", "admin", false));
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, new MockHttpServletResponse(), chain);
        assertNotNull(chain.getRequest());
    }

    @Test
    void invalidTokenRejectedWith401() throws Exception {
        MockHttpServletRequest request = request("/actuator/prometheus");
        request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer garbage.token.here");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, response, chain);
        assertEquals(401, response.getStatus());
        assertTrue(response.getContentAsString().contains("1002"));
        assertNull(chain.getRequest());
    }

    @Test
    void scrapeTokenPassesOnPrometheusOnly() throws Exception {
        metricsProperties.setScrapeToken("scrape-secret");

        MockHttpServletRequest prometheus = request("/actuator/prometheus");
        prometheus.addHeader(HttpHeaders.AUTHORIZATION, "Bearer scrape-secret");
        MockFilterChain prometheusChain = new MockFilterChain();
        filter.doFilter(prometheus, new MockHttpServletResponse(), prometheusChain);
        assertNotNull(prometheusChain.getRequest(), "configured scrape token must open prometheus");

        // 抓取 token 不得打开其他 actuator 端点
        for (String uri : new String[] {"/actuator/metrics", "/actuator/info", "/actuator/env"}) {
            MockHttpServletRequest other = request(uri);
            other.addHeader(HttpHeaders.AUTHORIZATION, "Bearer scrape-secret");
            MockHttpServletResponse response = new MockHttpServletResponse();
            MockFilterChain chain = new MockFilterChain();
            filter.doFilter(other, response, chain);
            assertEquals(401, response.getStatus(), uri);
            assertNull(chain.getRequest(), uri + " must stay JWT-only");
        }
    }

    @Test
    void wrongScrapeTokenRejectedWith401() throws Exception {
        metricsProperties.setScrapeToken("scrape-secret");
        MockHttpServletRequest request = request("/actuator/prometheus");
        request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer wrong-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, response, chain);
        assertEquals(401, response.getStatus());
        assertNull(chain.getRequest());
    }

    @Test
    void blankScrapeTokenKeepsPrometheusLocked() throws Exception {
        metricsProperties.setScrapeToken("  ");
        MockHttpServletRequest request = request("/actuator/prometheus");
        request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer   ");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, response, chain);
        assertEquals(401, response.getStatus());
        assertNull(chain.getRequest());
    }

    @Test
    void nonActuatorPathsUnaffected() throws Exception {
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request("/schedule/job/list"), new MockHttpServletResponse(), chain);
        assertNotNull(chain.getRequest());
    }
}
