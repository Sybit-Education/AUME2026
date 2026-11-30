package de.seezeit.aume.attachment;

import io.minio.MinioClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration
@Profile("prod")
class S3StorageConfig {
    @Bean(destroyMethod = "close")
    MinioClient attachmentMinioClient(@Value("${aume.storage.s3.endpoint}") String endpoint,
            @Value("${aume.storage.s3.access-key}") String accessKey,
            @Value("${aume.storage.s3.secret-key}") String secretKey,
            @Value("${aume.storage.s3.region}") String region) {
        return MinioClient.builder().endpoint(endpoint).credentials(accessKey, secretKey).region(region).build();
    }
}
