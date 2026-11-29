package de.seezeit.aume.attachment;

import static org.assertj.core.api.Assertions.assertThat;
import java.nio.file.Files;
import java.nio.file.Path;
import io.minio.MinioClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class S3StorageConfigTests {
    @TempDir Path directory;

    private final ApplicationContextRunner context = new ApplicationContextRunner()
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .withUserConfiguration(S3StorageConfig.class)
        .withPropertyValues("spring.profiles.active=prod", "aume.storage.s3.access-key=test-backend");

    @Test
    void productionLoadsMountedPasswordThroughSpringConfiguration() throws Exception {
        Files.writeString(directory.resolve("S3_SECRET_KEY"), "mounted-secret-password  ");
        context.withPropertyValues("spring.config.import=configtree:" + directory + "/").run(app -> {
            assertThat(app).hasSingleBean(MinioClient.class);
            assertThat(app.getEnvironment().getProperty("aume.storage.s3.secret-key"))
                .isEqualTo("mounted-secret-password  ");
        });
    }

    @Test
    void productionFailsWhenPasswordIsEmpty() {
        context.withPropertyValues("aume.storage.s3.secret-key=")
            .run(app -> assertThat(app).hasFailed());
    }
}
