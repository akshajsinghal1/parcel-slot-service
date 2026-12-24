package dev.akshaj.parcelslots.config;

import java.io.IOException;
import java.time.Duration;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.context.SmartLifecycle;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Lets clients move to other replicas before this one stops. Kubernetes only keeps new connections away from a stopping
 * pod: clients go on using the ones they have open, and Tomcat drops requests on those as soon as its graceful shutdown
 * begins. So before that, the app keeps answering for a while and asks every client to close its connection.
 */
@Component
class ConnectionDraining extends OncePerRequestFilter implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(ConnectionDraining.class);

    private final Duration drainTime;
    private volatile boolean running;
    private volatile boolean draining;

    ConnectionDraining(SlotProperties properties) {
        this.drainTime = properties.shutdown().drainTime();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (draining) {
            response.setHeader(HttpHeaders.CONNECTION, "close");
        }
        chain.doFilter(request, response);
    }

    @Override
    public void start() {
        draining = false;
        running = true;
    }

    /** Runs before the web server's own shutdown: beans in the default phase are the first to stop. */
    @Override
    public void stop() {
        draining = true;
        if (drainTime.isPositive()) {
            log.info("Asking clients to close their connections for {} before shutting down", drainTime);
            try {
                Thread.sleep(drainTime);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
