package work.osmosis.cart.web;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;

/**
 * Makes sure an uploaded photo really is the JPEG, PNG or WebP it claims to be, and keeps only the
 * picture: where it was taken, the camera, the date, comments and the like are dropped. The page
 * normally redraws a photo before sending it, which already drops all of that; this covers the
 * photos it sends as they are. A JPEG keeps which way up it goes, so it still shows the right way.
 */
final class PhotoCleaner {

    enum Kind {
        JPEG("jpg"), PNG("png"), WEBP("webp");

        final String extension;

        Kind(String extension) {
            this.extension = extension;
        }
    }

    /** The bytes are not a whole picture of the kind they claim. */
    static final class Unreadable extends Exception {
        Unreadable() {
            super(null, null, false, false);
        }
    }

    private PhotoCleaner() {
    }

    /** The kind the first bytes show, or null when they are none of the three. */
    static Kind kindOf(byte[] b) {
        if (b.length >= 3 && u(b, 0) == 0xFF && u(b, 1) == 0xD8 && u(b, 2) == 0xFF) {
            return Kind.JPEG;
        }
        if (b.length >= 8 && u(b, 0) == 0x89 && is(b, 1, "PNG\r\n\u001a\n")) {
            return Kind.PNG;
        }
        if (b.length >= 12 && is(b, 0, "RIFF") && is(b, 8, "WEBP")) {
            return Kind.WEBP;
        }
        return null;
    }

    static byte[] clean(byte[] b, Kind kind) throws Unreadable {
        try {
            return switch (kind) {
                case JPEG -> jpeg(b);
                case PNG -> png(b);
                case WEBP -> webp(b);
            };
        } catch (IndexOutOfBoundsException e) {
            throw new Unreadable();
        }
    }

    // ── JPEG ──
    // Kept: the picture's own segments, JFIF (pixel size), the colour profile and Adobe's colour
    // note. Dropped: EXIF and XMP (camera, place, date), other makers' blocks, comments, and
    // anything after the picture's end (phones hang extra pictures there, each with its own EXIF).

    private static byte[] jpeg(byte[] b) throws Unreadable {
        int orientation = jpegOrientation(b);
        ByteArrayOutputStream out = new ByteArrayOutputStream(b.length);
        out.write(0xFF);
        out.write(0xD8);
        boolean orientationWritten = orientation <= 1;
        int p = 2;
        while (true) {
            if (p >= b.length || u(b, p) != 0xFF) {
                throw new Unreadable();
            }
            while (p < b.length && u(b, p) == 0xFF) {
                p++;
            }
            if (p >= b.length) {
                throw new Unreadable();
            }
            int marker = u(b, p++);
            if (marker == 0xD9) {
                out.write(0xFF);
                out.write(0xD9);
                return out.toByteArray();
            }
            if (marker == 0x01 || (marker >= 0xD0 && marker <= 0xD7)) {
                out.write(0xFF);
                out.write(marker);
                continue;
            }
            if (p + 2 > b.length) {
                throw new Unreadable();
            }
            int length = (u(b, p) << 8) | u(b, p + 1);
            if (length < 2 || p + length > b.length) {
                throw new Unreadable();
            }
            boolean app0 = marker == 0xE0;
            if (keepJpeg(marker, b, p + 2, length - 2)) {
                if (!orientationWritten && !app0) {
                    out.writeBytes(orientationSegment(orientation));
                    orientationWritten = true;
                }
                out.write(0xFF);
                out.write(marker);
                out.write(b, p, length);
            }
            p += length;
            if (marker == 0xDA) {
                int q = p;
                while (true) {
                    if (q + 1 >= b.length) {
                        throw new Unreadable();
                    }
                    if (u(b, q) == 0xFF) {
                        int next = u(b, q + 1);
                        if (next == 0x00 || (next >= 0xD0 && next <= 0xD7)) {
                            q += 2;
                            continue;
                        }
                        if (next != 0xFF) {
                            break;
                        }
                    }
                    q++;
                }
                out.write(b, p, q - p);
                p = q;
            }
        }
    }

    private static boolean keepJpeg(int marker, byte[] b, int at, int length) {
        if (marker == 0xE0) {
            return startsWith(b, at, length, "JFIF\0");
        }
        if (marker == 0xE2) {
            return startsWith(b, at, length, "ICC_PROFILE\0");
        }
        if (marker == 0xEE) {
            return startsWith(b, at, length, "Adobe");
        }
        return !(marker >= 0xE1 && marker <= 0xEF) && marker != 0xFE;
    }

    /** Which way up the photo goes (1 to 8) from its EXIF, or 0 when it does not say. */
    private static int jpegOrientation(byte[] b) {
        int p = 2;
        while (p + 4 <= b.length && u(b, p) == 0xFF) {
            int marker = u(b, p + 1);
            if (marker == 0xDA || marker == 0xD9) {
                return 0;
            }
            int length = (u(b, p + 2) << 8) | u(b, p + 3);
            if (length < 2) {
                return 0;
            }
            if (marker == 0xE1 && startsWith(b, p + 4, length - 2, "Exif\0\0")) {
                int found = exifOrientation(b, p + 10, Math.min(b.length, p + 2 + length));
                if (found != 0) {
                    return found;
                }
            }
            p += 2 + length;
        }
        return 0;
    }

    private static int exifOrientation(byte[] b, int tiff, int end) {
        if (tiff + 8 > end) {
            return 0;
        }
        boolean big = is(b, tiff, "MM");
        if (!big && !is(b, tiff, "II")) {
            return 0;
        }
        long ifd = tiff + read(b, tiff + 4, 4, big);
        if (ifd + 2 > end) {
            return 0;
        }
        int count = (int) read(b, (int) ifd, 2, big);
        for (int i = 0; i < count; i++) {
            int entry = (int) ifd + 2 + 12 * i;
            if (entry + 12 > end) {
                return 0;
            }
            if (read(b, entry, 2, big) == 0x0112 && read(b, entry + 2, 2, big) == 3) {
                int value = (int) read(b, entry + 8, 2, big);
                return value >= 1 && value <= 8 ? value : 0;
            }
        }
        return 0;
    }

    /** A fresh EXIF block that says only which way up the photo goes. */
    private static byte[] orientationSegment(int orientation) {
        return new byte[] {
            (byte) 0xFF, (byte) 0xE1, 0, 34,
            'E', 'x', 'i', 'f', 0, 0,
            'M', 'M', 0, 42, 0, 0, 0, 8,
            0, 1,
            0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, (byte) orientation, 0, 0,
            0, 0, 0, 0
        };
    }

    // ── PNG ──
    // Kept: the picture's chunks and those that say how to show its colours. Dropped: text, EXIF,
    // dates and any other note, and anything after the end.

    private static final Set<String> PNG_KEPT = Set.of("tRNS", "cHRM", "gAMA", "iCCP", "sBIT", "sRGB", "cICP",
            "mDCV", "cLLI", "bKGD", "pHYs", "acTL", "fcTL", "fdAT");

    private static byte[] png(byte[] b) throws Unreadable {
        ByteArrayOutputStream out = new ByteArrayOutputStream(b.length);
        out.write(b, 0, 8);
        int p = 8;
        boolean first = true;
        while (true) {
            if (p + 12 > b.length) {
                throw new Unreadable();
            }
            long length = read(b, p, 4, true);
            if (length > b.length - p - 12) {
                throw new Unreadable();
            }
            String type = new String(b, p + 4, 4, StandardCharsets.ISO_8859_1);
            if (first && !type.equals("IHDR")) {
                throw new Unreadable();
            }
            first = false;
            int whole = 12 + (int) length;
            boolean critical = Character.isUpperCase(type.charAt(0));
            if (critical || PNG_KEPT.contains(type)) {
                out.write(b, p, whole);
            }
            p += whole;
            if (type.equals("IEND")) {
                return out.toByteArray();
            }
        }
    }

    // ── WebP ──
    // Dropped: the EXIF and XMP chunks, and the header's note that they are there.

    private static byte[] webp(byte[] b) throws Unreadable {
        long declared = read(b, 4, 4, false);
        int end = (int) Math.min(b.length, declared + 8);
        ByteArrayOutputStream chunks = new ByteArrayOutputStream(b.length);
        int p = 12;
        boolean picture = false;
        while (p + 8 <= end) {
            String type = new String(b, p, 4, StandardCharsets.ISO_8859_1);
            long size = read(b, p + 4, 4, false);
            long whole = 8 + size + (size & 1);
            if (size > end - p - 8) {
                throw new Unreadable();
            }
            int length = (int) Math.min(whole, end - p);
            if (type.equals("VP8 ") || type.equals("VP8L") || type.equals("ANMF")) {
                picture = true;
            }
            if (type.equals("VP8X")) {
                if (size < 1) {
                    throw new Unreadable();
                }
                byte[] chunk = java.util.Arrays.copyOfRange(b, p, p + length);
                chunk[8] &= (byte) ~0x0C;
                chunks.writeBytes(chunk);
            } else if (!type.equals("EXIF") && !type.equals("XMP ")) {
                chunks.write(b, p, length);
            }
            p += length;
        }
        if (!picture) {
            throw new Unreadable();
        }
        byte[] body = chunks.toByteArray();
        ByteArrayOutputStream out = new ByteArrayOutputStream(body.length + 12);
        out.writeBytes("RIFF".getBytes(StandardCharsets.ISO_8859_1));
        int size = body.length + 4;
        out.write(size);
        out.write(size >>> 8);
        out.write(size >>> 16);
        out.write(size >>> 24);
        out.writeBytes("WEBP".getBytes(StandardCharsets.ISO_8859_1));
        out.writeBytes(body);
        return out.toByteArray();
    }

    // ── Bytes ──

    private static int u(byte[] b, int i) {
        return b[i] & 0xFF;
    }

    private static boolean is(byte[] b, int at, String ascii) {
        if (at < 0 || at + ascii.length() > b.length) {
            return false;
        }
        for (int i = 0; i < ascii.length(); i++) {
            if (u(b, at + i) != ascii.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    private static boolean startsWith(byte[] b, int at, int length, String ascii) {
        return length >= ascii.length() && is(b, at, ascii);
    }

    private static long read(byte[] b, int at, int bytes, boolean bigEndian) {
        long v = 0;
        for (int i = 0; i < bytes; i++) {
            int shift = bigEndian ? 8 * (bytes - 1 - i) : 8 * i;
            v |= (long) u(b, at + i) << shift;
        }
        return v;
    }
}
