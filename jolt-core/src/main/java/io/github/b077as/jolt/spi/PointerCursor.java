package io.github.b077as.jolt.spi;

/** The shapes of the pointer an {@link EmbeddedView} asks its host for. */
public enum PointerCursor {
    DEFAULT, TEXT, HAND, WAIT, PROGRESS, CROSSHAIR, MOVE, NOT_ALLOWED, HELP,
    RESIZE_EW, RESIZE_NS, RESIZE_NESW, RESIZE_NWSE, NONE
}
