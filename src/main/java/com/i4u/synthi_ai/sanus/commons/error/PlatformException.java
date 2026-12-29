package com.i4u.synthi_ai.sanus.commons.error;

/** Expected refusal, returned as RFC 9457. The caller sees the message: never put personal data in it. */
public class PlatformException extends RuntimeException {

    public enum Kind {UNPROCESSABLE, NOT_FOUND, FORBIDDEN, CONFLICT, TOO_MANY, UNAVAILABLE}

    private final Kind kind;

    public PlatformException(Kind kind, String message) {
        this(kind, message, null);
    }

    public PlatformException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }

    public static void check(boolean condition, String message) {
        require(condition, Kind.UNPROCESSABLE, message);
    }

    public static void require(boolean condition, Kind kind, String message) {
        if (!condition) {
            throw new PlatformException(kind, message);
        }
    }
}
