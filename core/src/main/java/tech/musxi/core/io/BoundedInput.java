package tech.musxi.core.io;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** Reads a small file up to its byte limit. The caller retains ownership of the stream. */
public final class BoundedInput {
    private BoundedInput() {}

    public static byte[] read(InputStream input, int limit) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[1024];
        int count;
        while ((count = input.read(buffer)) != -1) {
            if (count > limit - output.size()) {
                throw new IOException("Private storage file exceeds its size limit.");
            }
            output.write(buffer, 0, count);
        }
        return output.toByteArray();
    }
}
