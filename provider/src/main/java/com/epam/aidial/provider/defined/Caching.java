package com.epam.aidial.provider.defined;

import com.epam.aidial.provider.api.CacheBreakpoint;
import org.jspecify.annotations.Nullable;

/** What an API tells DIAL Core about the prompt cache of its upstream. */
public interface Caching {

    /** An upstream that caches nothing DIAL Core could pin: no breakpoint, no cache headers. */
    Caching NONE = new Caching() {
        @Override
        public @Nullable CacheBreakpoint breakpoint(byte[] request) {
            return null;
        }

        @Override
        public boolean cached(byte[] answer) {
            return false;
        }
    };

    /**
     * The longest prefix of the request the upstream may cache, as DIAL Core pins it. Asked only when DIAL Core asked
     * for a breakpoint.
     *
     * @return null for none
     */
    @Nullable
    CacheBreakpoint breakpoint(byte[] request);

    /** Whether the answer of the upstream says the prefix was read from the cache or written to it. */
    boolean cached(byte[] answer);
}
