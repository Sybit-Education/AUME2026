package de.seezeit.aume.attachment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.util.UUID;
import io.minio.MinioClient;
import io.minio.StatObjectArgs;
import io.minio.StatObjectResponse;
import io.minio.errors.ErrorResponseException;
import io.minio.messages.ErrorResponse;
import org.junit.jupiter.api.Test;

class S3AttachmentStorageTests {
    private final MinioClient client = mock(MinioClient.class);
    private final S3AttachmentStorage storage = new S3AttachmentStorage(client, "seezeit-attachments");

    @Test
    void missingObjectsAreDifferentFromAnUnavailableStore() throws Exception {
        var missing = mock(ErrorResponseException.class);
        var response = mock(ErrorResponse.class);
        when(response.code()).thenReturn("NoSuchKey");
        when(missing.errorResponse()).thenReturn(response);
        when(client.statObject(any(StatObjectArgs.class))).thenThrow(missing);
        assertThat(storage.load(UUID.randomUUID().toString()).exists()).isFalse();

        when(response.code()).thenReturn("AccessDenied");
        assertThatThrownBy(() -> storage.load(UUID.randomUUID().toString()).exists())
            .isInstanceOf(StorageUnavailableException.class);
    }

    @Test
    void connectionFailuresAreNotReportedAsMissingFiles() throws Exception {
        when(client.statObject(any(StatObjectArgs.class))).thenThrow(new IllegalStateException("Connection refused"));
        assertThatThrownBy(() -> storage.load(UUID.randomUUID().toString()).exists())
            .isInstanceOf(StorageUnavailableException.class);
    }

    @Test
    void resourceLengthDoesNotDownloadTheObject() throws Exception {
        var stat = mock(StatObjectResponse.class);
        when(stat.size()).thenReturn(1234L);
        when(client.statObject(any(StatObjectArgs.class))).thenReturn(stat);
        var resource = storage.load(UUID.randomUUID().toString());
        assertThat(resource.exists()).isTrue();
        assertThat(resource.contentLength()).isEqualTo(1234L);
        verify(client, times(1)).statObject(any(StatObjectArgs.class));
        verifyNoMoreInteractions(client);
    }

    @Test
    void rejectsNonOpaqueKeysBeforeContactingTheStore() {
        for (var key : new String[]{"../private", "some/file", "", "00000000-0000-0000-0000-00000000000A"}) {
            assertThatThrownBy(() -> storage.load(key)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> storage.delete(key)).isInstanceOf(IllegalArgumentException.class);
        }
        verifyNoInteractions(client);
    }
}
