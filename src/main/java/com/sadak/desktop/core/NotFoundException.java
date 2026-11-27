package com.sadak.desktop.core;

/** A record the user asked for does not exist (any more). */
public class NotFoundException extends BusinessException {

    public NotFoundException(String what, Object id) {
        super(what + " " + id + " was not found");
    }
}
