package com.masrufi.framework.domain.murabaha.journey;

public class MurabahaCaseNotFoundException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public MurabahaCaseNotFoundException(String message) {
        super(message);
    }
}
