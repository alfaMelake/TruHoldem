package com.truholdem.listener;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.context.WebServerInitializedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Publishes the port the backend came up on, so the Angular dev server can proxy to it
 * without the port being configured in two places.
 *
 * <p>The file location is resolved from the project layout rather than from the working
 * directory. It used to be the literal relative path {@code ../.backend-port}, which
 * resolves somewhere different depending on where the process was launched from: starting
 * the backend from {@code backend/} wrote {@code <repo>/.backend-port} while starting it
 * from the repository root wrote a file one level above the repository. The dev server
 * reads only the first of those, so a backend started from the "wrong" directory would
 * silently leave the proxy pointing at a stale port and every API call would fail.
 */
@Component
public class PortFileWriter implements ApplicationListener<WebServerInitializedEvent> {

    private static final Logger logger = LoggerFactory.getLogger(PortFileWriter.class);

    private static final String PORT_FILE_NAME = ".backend-port";

    /** Marks the repository root: the dev server's proxy config reads the file beside it. */
    private static final String ROOT_MARKER = "frontend/proxy.conf.js";

    /** How far to walk up looking for the marker before giving up. */
    private static final int MAX_DEPTH = 6;

    private final String configuredPath;

    public PortFileWriter(@Value("${app.port-file:}") String configuredPath) {
        this.configuredPath = configuredPath;
    }

    @Override
    public void onApplicationEvent(WebServerInitializedEvent event) {
        int port = event.getWebServer().getPort();

        Path portFile = resolvePortFile();
        if (portFile == null) {
            logger.debug("No project root found; not publishing the backend port");
            return;
        }

        try {
            Files.writeString(portFile, String.valueOf(port));
            portFile.toFile().deleteOnExit();
            logger.info("Backend running on port {} (published to {})", port, portFile.toAbsolutePath());
        } catch (IOException e) {
            logger.warn("Could not write port file {}: {}", portFile, e.getMessage());
        }
    }

    /**
     * The file to publish the port to, or null when this does not look like a checkout
     * (a packaged deployment, for instance, where nothing reads the file).
     */
    private Path resolvePortFile() {
        if (configuredPath != null && !configuredPath.isBlank()) {
            return Paths.get(configuredPath);
        }

        Path dir = Paths.get("").toAbsolutePath();
        for (int depth = 0; depth <= MAX_DEPTH && dir != null; depth++) {
            if (Files.exists(dir.resolve(ROOT_MARKER))) {
                return dir.resolve(PORT_FILE_NAME);
            }
            dir = dir.getParent();
        }

        return null;
    }
}
