package com.epam.aidial.provider.openai;

import com.epam.aidial.provider.defined.ApiDefinition;
import com.epam.aidial.provider.defined.Upstream;
import com.epam.aidial.provider.defined.Vendor;
import com.epam.aidial.provider.upstream.UpstreamRefusedException;
import io.vertx.core.Future;

/**
 * The platform of an API, and any server that speaks it at a base URL (a self-hosted one, a gateway): the key is the
 * bearer token, and there is no other credential to fall back on.
 */
final class PlatformVendor implements Vendor<UpstreamAddress> {

    private final String name;

    PlatformVendor(String name) {
        this.name = name;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public boolean claims(UpstreamAddress address) {
        return address.extra().vendor() == null && !AzureVendor.isAzureHost(address.host());
    }

    @Override
    public Upstream upstream(UpstreamAddress address, ApiDefinition api) {
        if (!address.path().endsWith(api.upstreamPath())) {
            throw UpstreamRefusedException.invalidEndpointFormat();
        }
        return new Upstream(address.endpoint(), address.headers(), context -> {
            var key = address.key();
            return key == null ? Future.failedFuture(UpstreamRefusedException.missingKey()) : address.bearerKey(key);
        });
    }
}
