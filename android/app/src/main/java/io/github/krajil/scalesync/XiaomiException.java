package io.github.krajil.scalesync;

/** An answer from Xiaomi that the user should see. */
class XiaomiException extends Exception {
    XiaomiException(String message) {
        super(message);
    }
}
