package de.seezeit.aume.attachment;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.util.Set;
import java.util.UUID;
import io.minio.GetObjectArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.StatObjectArgs;
import io.minio.errors.ErrorResponseException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.AbstractResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

/** Privater S3-Speicher. Liefert Ressourcen zum Backend-Streaming, niemals öffentliche URLs. */
@Component
@Profile("prod")
public class S3AttachmentStorage implements AttachmentStorage {
    private static final Set<String> MISSING = Set.of("NoSuchKey", "NoSuchObject", "NotFound");
    private final MinioClient client;
    private final String bucket;

    public S3AttachmentStorage(MinioClient client, @Value("${aume.storage.s3.bucket}") String bucket) {
        this.client = client;
        this.bucket = bucket;
    }

    @Override
    public String save(MultipartFile file) {
        String key = UUID.randomUUID().toString();
        try (var input = file.getInputStream()) {
            client.putObject(PutObjectArgs.builder().bucket(bucket).object(key)
                .stream(input, file.getSize(), -1L).contentType("application/octet-stream").build());
            return key;
        } catch (Exception e) {
            throw new StorageUnavailableException(e);
        }
    }

    @Override
    public Resource load(String storageKey) {
        String key = StorageKeys.validate(storageKey);
        return new AbstractResource() {
            private long length = -1;
            @Override
            public String getDescription() { return "Private attachment " + key; }

            @Override
            public boolean exists() {
                try {
                    length = client.statObject(StatObjectArgs.builder().bucket(bucket).object(key).build()).size();
                    return true;
                } catch (ErrorResponseException e) {
                    if (MISSING.contains(e.errorResponse().code())) return false;
                    throw new StorageUnavailableException(e);
                } catch (Exception e) {
                    throw new StorageUnavailableException(e);
                }
            }

            @Override
            public long contentLength() throws IOException {
                if (length < 0 && !exists()) throw new FileNotFoundException(getDescription());
                return length;
            }

            @Override
            public InputStream getInputStream() throws IOException {
                try {
                    return client.getObject(GetObjectArgs.builder().bucket(bucket).object(key).build());
                } catch (ErrorResponseException e) {
                    if (MISSING.contains(e.errorResponse().code())) throw new FileNotFoundException(getDescription());
                    throw new IOException("Private attachment storage is unavailable", e);
                } catch (Exception e) {
                    throw new IOException("Private attachment storage is unavailable", e);
                }
            }
        };
    }

    @Override
    public void delete(String storageKey) {
        String key = StorageKeys.validate(storageKey);
        try {
            client.removeObject(RemoveObjectArgs.builder().bucket(bucket).object(key).build());
        } catch (Exception e) {
            throw new StorageUnavailableException(e);
        }
    }
}
