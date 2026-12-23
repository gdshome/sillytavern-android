package app.taproom.core;

import java.io.IOException;

/** A failure with a message that can be shown to the person as it is. */
public class StException extends IOException {
    public static final int OTHER = 0, NEED_LOGIN = 1, NEED_BASIC = 2, BLOCKED = 3, CONFLICT = 4, NEED_ACCESS = 5, UNREACHABLE = 6, CLOUDFLARE = 7;
    public final int kind;

    public StException(int kind, String message) { super(message); this.kind = kind; }

    public StException(String message) { this(OTHER, message); }
}
