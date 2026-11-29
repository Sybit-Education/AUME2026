package de.seezeit.aume.attachment;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

@ResponseStatus(value = HttpStatus.SERVICE_UNAVAILABLE, reason = "attachment_storage_unavailable")
public class StorageUnavailableException extends RuntimeException {
    StorageUnavailableException(Exception cause) {
        super("Private attachment storage is unavailable", cause);
    }
}
