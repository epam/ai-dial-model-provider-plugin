package com.epam.aidial.provider.defined;

import com.epam.aidial.provider.api.AdapterRequest;
import com.epam.aidial.provider.upstream.UpstreamRefusedException;
import java.util.List;
import java.util.function.Function;

/**
 * The vendors of a plugin. The plugin and what the request says of its upstream ({@code X-Upstream-Endpoint} and
 * {@code X-Upstream-Extra-Data}) tell them apart: an upstream is no vendor's, or one's.
 *
 * @param <A> the address the plugin reads of the request
 */
public final class Vendors<A> implements UpstreamResolver {

    private final String plugin;
    private final Function<AdapterRequest, A> address;
    private final List<Vendor<A>> vendors;

    /**
     * @param address throws {@link UpstreamRefusedException} when the request has no address
     */
    public Vendors(String plugin, Function<AdapterRequest, A> address, List<Vendor<A>> vendors) {
        this.plugin = plugin;
        this.address = address;
        this.vendors = List.copyOf(vendors);
    }

    @Override
    public Upstream resolve(AdapterRequest request, ApiDefinition api) {
        var upstreamAddress = address.apply(request);
        return of(upstreamAddress, api).upstream(upstreamAddress, api);
    }

    /**
     * @throws UpstreamRefusedException when no vendor claims the address
     * @throws IllegalStateException when more than one does: the vendors of a plugin must not overlap
     */
    public Vendor<A> of(A address, ApiDefinition api) {
        var claiming = vendors.stream().filter(vendor -> vendor.claims(address)).toList();
        if (claiming.isEmpty()) {
            throw UpstreamRefusedException.badGateway(
                    "The " + plugin + " plugin does not serve the " + api.name() + " from this upstream");
        }
        if (claiming.size() > 1) {
            throw new IllegalStateException("The vendors of the " + plugin + " plugin overlap: "
                    + claiming.stream().map(Vendor::name).toList());
        }
        return claiming.getFirst();
    }
}
