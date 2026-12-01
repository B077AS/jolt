package io.github.b077as.jolt.win32;

import java.lang.foreign.MemoryLayout;
import java.lang.foreign.StructLayout;

import static java.lang.foreign.ValueLayout.JAVA_INT;

/** A Win32 {@code POINT}, passed by value to {@code SendMouseInput}. */
final class EmbeddedPoint {

    static final StructLayout LAYOUT = MemoryLayout.structLayout(JAVA_INT.withName("x"), JAVA_INT.withName("y"));

    private EmbeddedPoint() {}
}
