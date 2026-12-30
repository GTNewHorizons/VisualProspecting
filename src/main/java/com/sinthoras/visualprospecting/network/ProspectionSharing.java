package com.sinthoras.visualprospecting.network;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.minecraft.entity.player.EntityPlayerMP;

import com.gtnewhorizon.gtnhlib.eventbus.EventBusSubscriber;
import com.sinthoras.visualprospecting.Config;
import com.sinthoras.visualprospecting.VP;
import com.sinthoras.visualprospecting.database.ClientCache;
import com.sinthoras.visualprospecting.database.OreVeinPosition;
import com.sinthoras.visualprospecting.database.TransferCache;
import com.sinthoras.visualprospecting.database.UndergroundFluidPosition;
import com.sinthoras.visualprospecting.teams.TeamProspectionDispatcher;
import com.sinthoras.visualprospecting.utils.VPByteBufUtils;

import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.PlayerEvent.PlayerLoggedOutEvent;
import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import io.netty.buffer.ByteBuf;

public class ProspectionSharing implements IMessage {

    private static final int BYTES_OVERHEAD = Byte.BYTES + 3 * Byte.BYTES + 2 * Integer.BYTES;

    final List<OreVeinPosition> oreVeins = new ArrayList<>();
    final List<UndergroundFluidPosition> undergroundFluids = new ArrayList<>();
    private int bytesUsed = BYTES_OVERHEAD;
    boolean isFirstMessage = false;
    boolean isLastMessage = false;
    boolean routeToTeam = false;

    public ProspectionSharing() {}

    public int putOreVeins(List<OreVeinPosition> oreVeins) {
        int addedOreVeins = 0;
        for (OreVeinPosition vein : oreVeins) {
            final int veinByteSize = vein.getPacketBytes();

            if ((bytesUsed + veinByteSize) > VP.uploadSizePerPacketInBytes) break;
            this.oreVeins.add(vein);
            bytesUsed += veinByteSize;
            addedOreVeins++;
        }

        return addedOreVeins;
    }

    public int putOreUndergroundFluids(List<UndergroundFluidPosition> undergroundFluids) {
        final int availableBytes = VP.uploadSizePerPacketInBytes - bytesUsed;
        final int maxAddedUndergroundFluids = availableBytes / UndergroundFluidPosition.BYTES;
        final int addedUndergroundFluids = Math.min(undergroundFluids.size(), maxAddedUndergroundFluids);
        this.undergroundFluids.addAll(undergroundFluids.subList(0, addedUndergroundFluids));
        bytesUsed += addedUndergroundFluids * UndergroundFluidPosition.BYTES;
        return addedUndergroundFluids;
    }

    public void setFirstMessage(boolean isFirstMessage) {
        this.isFirstMessage = isFirstMessage;
    }

    public void setLastMessage(boolean isLastMessage) {
        this.isLastMessage = isLastMessage;
    }

    public void setRouteToTeam(boolean routeToTeam) {
        this.routeToTeam = routeToTeam;
    }

    public int getPacketBytes() {
        return BYTES_OVERHEAD + oreVeins.stream().mapToInt(OreVeinPosition::getPacketBytes).sum()
                + UndergroundFluidPosition.BYTES * undergroundFluids.size();
    }

    @Override
    public void fromBytes(ByteBuf buf) {
        isFirstMessage = buf.readByte() > 0;
        isLastMessage = buf.readByte() > 0;
        routeToTeam = buf.readByte() > 0;

        oreVeins.addAll(VPByteBufUtils.ReadOreVeinPositions(buf));
        undergroundFluids.addAll(VPByteBufUtils.ReadUndergroundFluidPositions(buf));
    }

    @Override
    public void toBytes(ByteBuf buf) {
        buf.writeByte(isFirstMessage ? 1 : 0);
        buf.writeByte(isLastMessage ? 1 : 0);
        buf.writeByte(routeToTeam ? 1 : 0);

        VPByteBufUtils.WriteOreVeinPositions(buf, oreVeins);
        VPByteBufUtils.WriteUndergroundFluidPositions(buf, undergroundFluids);
    }

    @EventBusSubscriber
    public static class ServerHandler implements IMessageHandler<ProspectionSharing, IMessage> {

        private static final Map<UUID, Upload> uploads = new HashMap<>();
        // players an admin asked for a team upload
        private static final Set<UUID> teamUploadRequests = new HashSet<>();

        public static void requestTeamUpload(EntityPlayerMP player) {
            teamUploadRequests.add(player.getUniqueID());
            VP.network.sendTo(new RequestTeamUploadMessage(), player);
        }

        @Override
        public IMessage onMessage(ProspectionSharing message, MessageContext ctx) {
            final EntityPlayerMP player = ctx.getServerHandler().playerEntity;
            final UUID uuid = player.getUniqueID();
            final int packetBytes = message.getPacketBytes();

            // Optional todo: Integrate over time for proper checking
            if (packetBytes > VP.uploadSizePerPacketInBytes) {
                player.playerNetServerHandler.kickPlayerFromServer(
                        "Do not spam the server! Change your VisualProcessing configuration back to the servers!");
                return null;
            }
            if (message.isFirstMessage) {
                if (message.routeToTeam && !teamUploadRequests.remove(uuid)) {
                    return null;
                }
                uploads.put(uuid, new Upload(message.routeToTeam));
            }
            final Upload upload = uploads.get(uuid);
            if (upload == null) {
                return null;
            }
            upload.bytes += packetBytes;
            // at least 1 MB, so logs still work with the setting at 0
            if (upload.bytes > (long) Math.max(Config.maxTransferCacheSizeMB, 1) << 20) {
                uploads.remove(uuid);
                return null;
            }
            upload.oreVeins.addAll(message.oreVeins);
            upload.undergroundFluids.addAll(message.undergroundFluids);
            if (message.isLastMessage) {
                uploads.remove(uuid);
                if (upload.routeToTeam) {
                    TeamProspectionDispatcher.deliverProspectingResults(
                            player,
                            new ProspectingNotification(upload.oreVeins, upload.undergroundFluids),
                            false);
                } else {
                    TransferCache.instance.addClientProspectionData(
                            player.getPersistentID().toString(),
                            upload.oreVeins,
                            upload.undergroundFluids);
                }
            }
            return null;
        }

        @SubscribeEvent
        public static void onPlayerLogout(PlayerLoggedOutEvent event) {
            uploads.remove(event.player.getUniqueID());
            teamUploadRequests.remove(event.player.getUniqueID());
        }

        private static class Upload {

            final List<OreVeinPosition> oreVeins = new ArrayList<>();
            final List<UndergroundFluidPosition> undergroundFluids = new ArrayList<>();
            final boolean routeToTeam;
            long bytes;

            Upload(boolean routeToTeam) {
                this.routeToTeam = routeToTeam;
            }
        }
    }

    public static class ClientHandler implements IMessageHandler<ProspectionSharing, IMessage> {

        private static List<OreVeinPosition> oreVeins;
        private static List<UndergroundFluidPosition> undergroundFluids;

        @Override
        public IMessage onMessage(ProspectionSharing message, MessageContext ctx) {
            if (message.isFirstMessage) {
                oreVeins = new ArrayList<>();
                undergroundFluids = new ArrayList<>();
            }
            if (oreVeins == null || undergroundFluids == null) {
                return null;
            }
            oreVeins.addAll(message.oreVeins);
            undergroundFluids.addAll(message.undergroundFluids);
            if (message.isLastMessage) {
                ClientCache.instance.putOreVeins(oreVeins);
                ClientCache.instance.putUndergroundFluids(undergroundFluids);
            }
            return null;
        }
    }
}
