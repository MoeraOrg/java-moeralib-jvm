package org.moera.lib.http;

import java.net.ProtocolException;

/** The transport rejected the request URL, its address, or a redirect target. */
public class RejectedHttpTargetException extends ProtocolException {

    RejectedHttpTargetException(String message) {
        super(message);
    }

}
