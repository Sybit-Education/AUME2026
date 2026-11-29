package de.seezeit.aume.attachment;

import org.springframework.core.io.Resource;
import org.springframework.web.multipart.MultipartFile;

/** Private Bytespeicherung. Metadaten und Berechtigungen bleiben in den Fachservices. */
public interface AttachmentStorage {
    String save(MultipartFile file);
    Resource load(String storageKey);
    void delete(String storageKey);
}
