package com.talentpipe.demo;

import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/** Fails fast if the {@code demo} profile is ever combined with {@code prod}/{@code production}. */
@Component
@Profile("demo")
public class DemoProfileProdGuard {

    public DemoProfileProdGuard(Environment environment) {
        if (environment.acceptsProfiles(Profiles.of("prod", "production"))) {
            throw new IllegalStateException("The 'demo' profile must never be active in production.");
        }
    }
}
