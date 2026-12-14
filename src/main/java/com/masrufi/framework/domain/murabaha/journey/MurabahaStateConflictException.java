package com.masrufi.framework.domain.murabaha.journey;

public class MurabahaStateConflictException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final String code;

    public MurabahaStateConflictException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
