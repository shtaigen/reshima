package io.github.shtaigen.reshima.common.error;

/**
 * 400 with one {@code errors} entry, for a rule the service checks itself (for example BR-16). The message
 * is a fixed text from an ADR, never the rejected value. Named so it does not clash with
 * {@code jakarta.validation.ValidationException}.
 */
public final class InvalidFieldException extends ApiException {

    private final String field;
    private final String fixedMessage;

    public InvalidFieldException(String field, String fixedMessage) {
        this.field = field;
        this.fixedMessage = fixedMessage;
    }

    public String field() {
        return field;
    }

    public String fixedMessage() {
        return fixedMessage;
    }
}
