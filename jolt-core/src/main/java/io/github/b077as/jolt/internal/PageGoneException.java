package io.github.b077as.jolt.internal;

import io.github.b077as.jolt.JoltException;

/**
 * What was waiting for the page fails with this when the page's process ends. The crash is reported once, through
 * {@code onCrash}; what it takes down with it is expected and is not worth a warning each.
 */
public final class PageGoneException extends JoltException {

    public PageGoneException() {
        super("the web page process ended");
    }
}
