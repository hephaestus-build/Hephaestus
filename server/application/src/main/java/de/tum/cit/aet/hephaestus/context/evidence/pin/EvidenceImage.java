package de.tum.cit.aet.hephaestus.context.evidence.pin;

import de.tum.cit.aet.hephaestus.context.evidence.WorkReads;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Locale;
import java.util.Optional;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

/** Do not write unencrypted provider data to ImageIO's temporary files. Bound pixels before decompression. */
final class EvidenceImage {
    private EvidenceImage() {}

    static Optional<WorkReads.Image> decode(byte[] bytes) {
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) return Optional.empty();
            var reader = readers.next();
            try {
                var format = reader.getFormatName().toLowerCase(Locale.ROOT);
                if (!format.equals("png") && !format.equals("jpeg")) return Optional.empty();
                reader.setInput(input, true, true);
                if ((long) reader.getWidth(0) * reader.getHeight(0) > 16000000) return Optional.empty();
                reader.read(0).flush();
                return Optional.of(new WorkReads.Image("image/" + format, bytes, CanonicalDigest.sha256Hex(bytes)));
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException invalid) {
            return Optional.empty();
        }
    }
}
