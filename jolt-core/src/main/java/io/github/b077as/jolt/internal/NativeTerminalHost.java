package io.github.b077as.jolt.internal;

/** A window whose platform can run terminals. */
public interface NativeTerminalHost {

    PtyBackend ptyBackend();
}
