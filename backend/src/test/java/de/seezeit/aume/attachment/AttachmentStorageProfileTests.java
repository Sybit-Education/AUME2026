package de.seezeit.aume.attachment;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class AttachmentStorageProfileTests {
    private final ApplicationContextRunner context = new ApplicationContextRunner()
        .withUserConfiguration(FileAttachmentStorage.class, S3AttachmentStorage.class, S3StorageConfig.class)
        .withPropertyValues("aume.storage.location=unused-test-location",
            "aume.storage.s3.endpoint=http://localhost:9000", "aume.storage.s3.bucket=seezeit-attachments",
            "aume.storage.s3.region=us-east-1", "aume.storage.s3.access-key=test-backend",
            "aume.storage.s3.secret-key=test-secret-password");

    @Test
    void developmentUsesOnlyTheFilesystem() {
        context.withPropertyValues("spring.profiles.active=dev").run(app -> {
            assertThat(app).hasSingleBean(AttachmentStorage.class).hasSingleBean(FileAttachmentStorage.class);
            assertThat(app).doesNotHaveBean(S3AttachmentStorage.class);
        });
    }

    @Test
    void productionUsesOnlyS3EvenIfDevWasAlsoActivated() {
        context.withPropertyValues("spring.profiles.active=prod,dev").run(app -> {
            assertThat(app).hasSingleBean(AttachmentStorage.class).hasSingleBean(S3AttachmentStorage.class);
            assertThat(app).doesNotHaveBean(FileAttachmentStorage.class);
        });
    }

    @Test
    void otherProfilesDoNotRequireStorageConfiguration() {
        new ApplicationContextRunner()
            .withUserConfiguration(FileAttachmentStorage.class, S3AttachmentStorage.class, S3StorageConfig.class)
            .withPropertyValues("spring.profiles.active=test")
            .run(app -> assertThat(app).doesNotHaveBean(AttachmentStorage.class));
    }
}
