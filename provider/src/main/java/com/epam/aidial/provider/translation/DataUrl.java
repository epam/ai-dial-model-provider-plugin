package com.epam.aidial.provider.translation;

import java.util.Optional;

/** {@code data:<media type>;base64,<data>}: how the Responses API says a file it carries in the request. */
record DataUrl(String mediaType, String data) {

    private static final String PREFIX = "data:";
    private static final String BASE64 = ";base64,";

    /** Empty for anything that is not a base64 data URL. */
    static Optional<DataUrl> parse(String url) {
        int base64 = url.indexOf(BASE64);
        if (!url.startsWith(PREFIX) || base64 < 0) {
            return Optional.empty();
        }
        return Optional.of(
                new DataUrl(url.substring(PREFIX.length(), base64), url.substring(base64 + BASE64.length())));
    }

    String write() {
        return PREFIX + mediaType + BASE64 + data;
    }
}
