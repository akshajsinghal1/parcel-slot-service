package dev.akshaj.parcelslots.common;

/**
 * A business rule was violated. Thrown from services and turned into a problem response by
 * {@link ApiExceptionHandler}. Being unchecked, it also rolls back the surrounding transaction.
 */
public class ApiException extends RuntimeException {

    private final ErrorCode code;

    public ApiException(ErrorCode code, String detail) {
        super(detail);
        this.code = code;
    }

    public static ApiException notFound(String resource, Object id) {
        return new ApiException(ErrorCode.NOT_FOUND, resource + " " + id + " not found");
    }

    public ErrorCode code() {
        return code;
    }
}
