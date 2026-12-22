package com.epam.aidial.provider.defined;

import com.epam.aidial.provider.upstream.UpstreamRefusedException;

/**
 * A provider that serves some of the {@link ApiDefinition}s: Azure, OpenAI's platform, a self-hosted server, Vertex AI,
 * Bedrock. It knows its upstream's address and how to authenticate to it, and nothing of what the API says.
 *
 * @param <A> what a plugin reads of the request to tell upstreams apart: its endpoint and its extra data
 */
public interface Vendor<A> {

    String name();

    /** Whether the upstream at the address is this vendor's. Exactly one vendor of a plugin claims any address. */
    boolean claims(A address);

    /**
     * @throws UpstreamRefusedException when the vendor claims the address but does not serve the API at it
     */
    Upstream upstream(A address, ApiDefinition api);
}
