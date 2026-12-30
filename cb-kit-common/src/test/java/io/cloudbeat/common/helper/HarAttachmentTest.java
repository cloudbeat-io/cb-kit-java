package io.cloudbeat.common.helper;

import io.cloudbeat.common.har.model.HarEntry;
import io.cloudbeat.common.har.model.HarLog;
import io.cloudbeat.common.reporter.model.Attachment;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.*;

class HarAttachmentTest {
    @Test
    void noAttachmentWithoutNetworkTraffic() {
        assertNull(AttachmentHelper.prepareHarAttachment(null));            // the performance log is not turned on
        assertNull(AttachmentHelper.prepareHarAttachment(new HarLog()));
    }

    @Test
    void recordedTrafficIsAttached() throws Exception {
        final HarLog harLog = new HarLog();
        harLog.getEntries().add(new HarEntry());

        final Attachment attachment = AttachmentHelper.prepareHarAttachment(harLog);

        assertNotNull(attachment);
        final Path file = Paths.get(attachment.getFilePath());
        try {
            assertTrue(new String(Files.readAllBytes(file)).startsWith("onInputData({\"log\":{"));
        } finally {
            Files.deleteIfExists(file);
        }
    }
}
