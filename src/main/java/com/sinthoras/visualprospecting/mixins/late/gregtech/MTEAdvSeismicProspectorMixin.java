package com.sinthoras.visualprospecting.mixins.late.gregtech;

import static gregtech.api.util.GTUtility.ItemNBT.getNBT;
import static gregtech.api.util.GTUtility.ItemNBT.setNBT;

import java.text.MessageFormat;
import java.util.List;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

import com.sinthoras.visualprospecting.Tags;
import com.sinthoras.visualprospecting.Utils;
import com.sinthoras.visualprospecting.VP;
import com.sinthoras.visualprospecting.database.ServerCache;
import com.sinthoras.visualprospecting.database.UndergroundFluidPosition;

import gregtech.api.enums.ItemList;
import gregtech.api.enums.Materials;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.implementations.MTEBasicMachine;
import gregtech.api.util.GTUtility;
import gregtech.common.tileentities.machines.basic.MTEAdvSeismicProspector;
import ic2.core.Ic2Items;

@Mixin(value = MTEAdvSeismicProspector.class, remap = false)
public abstract class MTEAdvSeismicProspectorMixin extends MTEBasicMachine {

    @Shadow(remap = false)
    boolean ready = false;

    @Shadow(remap = false)
    int radius;

    public MTEAdvSeismicProspectorMixin() {
        super(0, "", "", 0, 0, "", 0, 0);
    }

    /**
     * @author SinTh0r4s
     * @reason Redirect game mechanics onto VP database
     */
    @Overwrite(remap = false)
    @Override
    public boolean onRightclick(IGregTechTileEntity igte, EntityPlayer aPlayer) {
        if (igte.isServerSide()) {
            ItemStack aStack = aPlayer.getCurrentEquippedItem();

            if (!ready && (GTUtility.consumeItems(aPlayer, aStack, Item.getItemFromBlock(Blocks.tnt), 16)
                    || GTUtility.consumeItems(aPlayer, aStack, Ic2Items.industrialTnt.getItem(), 8)
                    || GTUtility.consumeItems(aPlayer, aStack, Materials.Glyceryl, 4)
                    || GTUtility.consumeItems(aPlayer, aStack, ItemList.Block_Powderbarrel.getItem(), 2))) {

                this.ready = true;
                this.mMaxProgresstime = (aPlayer.capabilities.isCreativeMode ? 20 : 800);

            } else if (ready && mMaxProgresstime == 0
                    && aStack != null
                    && aStack.stackSize == 1
                    && aStack.getItem() == ItemList.Tool_DataStick.getItem()) {
                        this.ready = false;

                        final NBTTagCompound compound = getNBT(aStack);
                        compound.setString(Tags.BOOK_TITLE, GTUtility.ItemNBT.getRawProspectionDataName());
                        compound.setBoolean(Tags.VISUALPROSPECTING_FLAG, true);
                        compound.setByte(Tags.PROSPECTION_TIER, mTier);
                        compound.setInteger(Tags.PROSPECTION_DIMENSION_ID, igte.getWorld().provider.dimensionId);
                        compound.setInteger(Tags.PROSPECTION_BLOCK_X, igte.getXCoord());
                        compound.setInteger(Tags.PROSPECTION_BLOCK_Y, igte.getYCoord());
                        compound.setInteger(Tags.PROSPECTION_BLOCK_Z, igte.getZCoord());
                        compound.setInteger(Tags.PROSPECTION_ORE_RADIUS, radius);

                        final List<UndergroundFluidPosition> undergroundFluidPositions = ServerCache.instance
                                .prospectUndergroundFluidBlockRadius(
                                        aPlayer.worldObj,
                                        igte.getXCoord(),
                                        igte.getZCoord(),
                                        VP.undergroundFluidChunkProspectingBlockRadius);

                        compound.setInteger(
                                Tags.PROSPECTION_NUMBER_OF_UNDERGROUND_FLUID,
                                undergroundFluidPositions.size());

                        String[] fluidStrings = new String[9];
                        final int minUndergroundFluidX = Utils.mapToCornerUndergroundFluidChunkCoord(
                                Utils.coordBlockToChunk(
                                        igte.getXCoord() - VP.undergroundFluidChunkProspectingBlockRadius));
                        final int minUndergroundFluidZ = Utils.mapToCornerUndergroundFluidChunkCoord(
                                Utils.coordBlockToChunk(
                                        igte.getZCoord() - VP.undergroundFluidChunkProspectingBlockRadius));
                        for (UndergroundFluidPosition undergroundFluidPosition : undergroundFluidPositions) {
                            final int offsetUndergroundFluidX = (Utils.mapToCornerUndergroundFluidChunkCoord(
                                    undergroundFluidPosition.chunkX) - minUndergroundFluidX) >> 3;
                            final int offsetUndergroundFluidZ = (Utils.mapToCornerUndergroundFluidChunkCoord(
                                    undergroundFluidPosition.chunkZ) - minUndergroundFluidZ) >> 3;
                            final int undergroundFluidBookId = offsetUndergroundFluidX + offsetUndergroundFluidZ * 3;
                            fluidStrings[undergroundFluidBookId] = MessageFormat.format(
                                    "{0}: {1}-{2} {3}",
                                    undergroundFluidBookId,
                                    undergroundFluidPosition.getMinProduction() >> 1,
                                    undergroundFluidPosition.getMaxProduction() >> 1,
                                    undergroundFluidPosition.fluid.getLocalizedName());
                        }

                        compound.setString(Tags.PROSPECTION_FLUIDS, String.join("|", fluidStrings));
                        // The book text is built on the server, so it can not follow the reader's fluid unit setting.
                        // Only data written with the halved amounts carries this flag.
                        compound.setBoolean(Tags.PROSPECTION_FLUIDS_PER_OPERATION, true);

                        setNBT(aStack, compound);
                    }
        }
        return true;
    }
}
