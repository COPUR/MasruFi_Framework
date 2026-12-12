package com.masrufi.framework.application.contracts;

/**
 * Thrown when a caller requests an unsupported or unknown Islamic contract model identifier.
 */
public class IslamicContractNotFoundException extends RuntimeException {

    public IslamicContractNotFoundException(String contractType) {
        super("Unknown Islamic financing contract type: " + contractType);
    }
}
