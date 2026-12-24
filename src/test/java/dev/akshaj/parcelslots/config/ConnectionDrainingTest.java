package dev.akshaj.parcelslots.config;

import dev.akshaj.parcelslots.support.TestProperties;
import org.junit.jupiter.api.Test;

import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

class ConnectionDrainingTest {

    private final ConnectionDraining draining = new ConnectionDraining(TestProperties.defaults());

    @Test
    void leavesConnectionsOpenWhileRunning() throws Exception {
        draining.start();

        assertThat(connectionHeader()).isNull();
    }

    @Test
    void asksClientsToCloseTheirConnectionWhenStopping() throws Exception {
        draining.start();
        draining.stop();

        assertThat(connectionHeader()).isEqualTo("close");
    }

    @Test
    void stopsBeforeTheWebServer() {
        assertThat(draining.getPhase()).isGreaterThan(WebServerApplicationContext.GRACEFUL_SHUTDOWN_PHASE);
    }

    private String connectionHeader() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        draining.doFilter(new MockHttpServletRequest(), response, new MockFilterChain());
        return response.getHeader(HttpHeaders.CONNECTION);
    }
}
