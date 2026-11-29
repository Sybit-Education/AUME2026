package de.seezeit.aume.attachment;

import java.util.UUID;

final class StorageKeys {
    private StorageKeys() {}

    static String validate(String key) {
        if (key == null || !UUID.fromString(key).toString().equals(key)) {
            throw new IllegalArgumentException("Invalid storage key");
        }
        return key;
    }
}
