package dev.schism.planb.mixin;

import dev.schism.planb.realm.RealmIdentity;
import dev.schism.planb.realm.Worker;
import net.minecraft.client.User;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(User.class)
abstract class UserMixin implements RealmIdentity {
    @Override public String schism$realm() { return Worker.id(); }
}
