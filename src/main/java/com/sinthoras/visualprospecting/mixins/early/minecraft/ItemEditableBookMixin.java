package com.sinthoras.visualprospecting.mixins.early.minecraft;

import static gregtech.common.tileentities.machines.basic.MTEAdvSeismicProspector.PROSPECTION_BLOCK_X;
import static gregtech.common.tileentities.machines.basic.MTEAdvSeismicProspector.PROSPECTION_BLOCK_Z;
import static gregtech.common.tileentities.machines.basic.MTEAdvSeismicProspector.PROSPECTION_DIMENSION_ID;
import static gregtech.common.tileentities.machines.basic.MTEAdvSeismicProspector.PROSPECTION_ORE_RADIUS;

import java.util.List;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemEditableBook;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.sinthoras.visualprospecting.VP;
import com.sinthoras.visualprospecting.database.OreVeinPosition;
import com.sinthoras.visualprospecting.database.ServerCache;
import com.sinthoras.visualprospecting.database.UndergroundFluidPosition;
import com.sinthoras.visualprospecting.teams.TeamProspectionDispatcher;

@Mixin(value = ItemEditableBook.class)
public class ItemEditableBookMixin {

    @Inject(method = "onItemRightClick", at = @At("HEAD"))
    private void visualprospecting$onItemRightClick(ItemStack itemStack, World world, EntityPlayer entityPlayer,
            CallbackInfoReturnable<ItemStack> cir) {
        if (!world.isRemote) {
            final NBTTagCompound compound = itemStack.getTagCompound();
            if (compound != null && compound.hasKey(PROSPECTION_DIMENSION_ID)) {
                final int dimensionId = compound.getInteger(PROSPECTION_DIMENSION_ID);
                final int blockX = compound.getInteger(PROSPECTION_BLOCK_X);
                final int blockZ = compound.getInteger(PROSPECTION_BLOCK_Z);
                final int blockRadius = compound.getInteger(PROSPECTION_ORE_RADIUS);
                if (world.provider.dimensionId == dimensionId) {
                    final List<OreVeinPosition> foundOreVeins = ServerCache.instance
                            .prospectOreBlockRadius(dimensionId, blockX, blockZ, blockRadius);
                    final List<UndergroundFluidPosition> foundUndergroundFluids = ServerCache.instance
                            .prospectUndergroundFluidBlockRadius(
                                    world,
                                    blockX,
                                    blockZ,
                                    VP.undergroundFluidChunkProspectingBlockRadius);
                    TeamProspectionDispatcher.deliverProspectingResults(
                            (EntityPlayerMP) entityPlayer,
                            foundOreVeins,
                            foundUndergroundFluids);
                }
            }
        }
    }
}
