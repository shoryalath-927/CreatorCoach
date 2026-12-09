package com.creatorcoach.studio;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Reel Studio settings under "app.studio" in application.yml. */
@ConfigurationProperties(prefix = "app.studio")
public record StudioProperties(
        /** Base URL of the Python render worker, e.g. http://localhost:8001 */
        String workerUrl,
        /** Default Sarvam speaker for new projects. */
        String defaultSpeaker
) {}
