package com.epam.aidial.provider.defined;

import com.epam.aidial.provider.api.AdapterRequest;
import com.epam.aidial.provider.upstream.UpstreamRefusedException;

@FunctionalInterface
public interface UpstreamResolver {

    /**
     * @throws UpstreamRefusedException when the request names no upstream the API can be served from
     */
    Upstream resolve(AdapterRequest request, ApiDefinition api);
}
