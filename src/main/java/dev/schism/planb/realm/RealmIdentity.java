package dev.schism.planb.realm;

/** Applied to the real net.minecraft.client.User by the realm's Mixin transformer. */
public interface RealmIdentity {
    String schism$realm();
}
