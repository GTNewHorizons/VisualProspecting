package com.sinthoras.visualprospecting.mixinplugin;

import javax.annotation.Nonnull;

import com.gtnewhorizon.gtnhmixins.builders.IMixins;
import com.gtnewhorizon.gtnhmixins.builders.MixinBuilder;

public enum Mixins implements IMixins {

    // spotless:off
    // Vanilla Mixins
    MINECRAFT(new MixinBuilder()
            .addCommonMixins(
                    "minecraft.MinecraftServerAccessor",
                    "minecraft.ItemEditableBookMixin")
            .setPhase(Phase.EARLY));
    // spotless:on

    private final MixinBuilder builder;

    Mixins(MixinBuilder builder) {
        this.builder = builder;
    }

    @Nonnull
    @Override
    public MixinBuilder getBuilder() {
        return this.builder;
    }
}
