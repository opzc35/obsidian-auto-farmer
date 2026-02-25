package com.obsidianautofarmer;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.command.argument.BlockPosArgumentType;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal;

public class ObsidianAutoFarmerClient implements ClientModInitializer {
    private enum State {
        IDLE,
        MOVING_TO_CAULDRON,
        COLLECTING_LAVA,
        MOVING_TO_TARGET,
        PLACING_LAVA,
        MINING_OBSIDIAN
    }

    private static final String PREFIX = "[ObsidianFarmer] ";
    private static final int PLAYER_SCREEN_MAIN_INV_OFFSET = 9;

    private State state = State.IDLE;
    private int searchRadius = 24;
    private BlockPos targetPos = BlockPos.ORIGIN;
    private BlockPos currentCauldron;
    private int tickGate = 0;

    @Override
    public void onInitializeClient() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                literal("obsidianfarmer")
                        .then(literal("start")
                                .then(argument("radius", IntegerArgumentType.integer(1, 128))
                                        .then(argument("target", BlockPosArgumentType.blockPos())
                                                .executes(ctx -> start(
                                                        ctx.getSource(),
                                                        IntegerArgumentType.getInteger(ctx, "radius"),
                                                        BlockPosArgumentType.getBlockPos(ctx, "target")
                                                )))))
                        .then(literal("stop").executes(ctx -> stop(ctx.getSource())))
                        .then(literal("status").executes(ctx -> status(ctx.getSource())))
        ));

        ClientTickEvents.END_CLIENT_TICK.register(this::onTick);
    }

    private int start(FabricClientCommandSource source, int radius, BlockPos pos) {
        this.searchRadius = radius;
        this.targetPos = pos.toImmutable();
        this.currentCauldron = null;
        this.state = State.MOVING_TO_CAULDRON;
        send(source.getPlayer(), "已启动。范围=" + radius + "，目标=" + formatPos(pos));
        send(source.getPlayer(), "请确保已安装并启用 Baritone（会通过聊天消息 #goto/#stop 导航）。");
        return 1;
    }

    private int stop(FabricClientCommandSource source) {
        this.state = State.IDLE;
        this.currentCauldron = null;
        send(source.getPlayer(), "已停止。");
        sendBaritoneCommand(source.getPlayer(), "#stop");
        return 1;
    }

    private int status(FabricClientCommandSource source) {
        send(source.getPlayer(), "状态=" + state + "，当前坩埚=" + (currentCauldron == null ? "无" : formatPos(currentCauldron)));
        return 1;
    }

    private void onTick(MinecraftClient client) {
        if (client.player == null || client.world == null || state == State.IDLE) {
            return;
        }

        if (++tickGate < 5) {
            return;
        }
        tickGate = 0;

        ClientPlayerEntity player = client.player;
        World world = client.world;

        switch (state) {
            case MOVING_TO_CAULDRON -> runMoveToCauldron(player, world);
            case COLLECTING_LAVA -> runCollectLava(client, player, world);
            case MOVING_TO_TARGET -> runMoveToTarget(player);
            case PLACING_LAVA -> runPlaceLava(client, player, world);
            case MINING_OBSIDIAN -> runMineObsidian(client, player, world);
            default -> {
            }
        }
    }

    private void runMoveToCauldron(ClientPlayerEntity player, World world) {
        if (hasItem(player, Items.LAVA_BUCKET)) {
            state = State.MOVING_TO_TARGET;
            sendBaritoneGoto(player, targetPos);
            return;
        }

        if (currentCauldron == null || !isLavaFilledCauldron(world, currentCauldron)) {
            currentCauldron = findNearestLavaCauldron(player, world, searchRadius);
            if (currentCauldron == null) {
                return;
            }
            sendBaritoneGoto(player, currentCauldron);
        }

        if (isNear(player, currentCauldron, 3.0)) {
            state = State.COLLECTING_LAVA;
            sendBaritoneCommand(player, "#stop");
        }
    }

    private void runCollectLava(MinecraftClient client, ClientPlayerEntity player, World world) {
        if (!isLavaFilledCauldron(world, currentCauldron)) {
            currentCauldron = null;
            state = State.MOVING_TO_CAULDRON;
            return;
        }

        if (!selectItem(client, player, Items.BUCKET)) {
            send(player, "找不到桶，已暂停。请把桶放进物品栏。");
            state = State.IDLE;
            return;
        }

        BlockHitResult hit = new BlockHitResult(Vec3d.ofCenter(currentCauldron), Direction.UP, currentCauldron, false);
        client.interactionManager.interactBlock(player, Hand.MAIN_HAND, hit);
        player.swingHand(Hand.MAIN_HAND);

        if (hasItem(player, Items.LAVA_BUCKET)) {
            currentCauldron = null;
            state = State.MOVING_TO_TARGET;
            sendBaritoneGoto(player, targetPos);
        }
    }

    private void runMoveToTarget(ClientPlayerEntity player) {
        if (!hasItem(player, Items.LAVA_BUCKET)) {
            state = State.MOVING_TO_CAULDRON;
            return;
        }

        if (!isNear(player, targetPos, 2.5)) {
            return;
        }

        sendBaritoneCommand(player, "#stop");
        state = State.PLACING_LAVA;
    }

    private void runPlaceLava(MinecraftClient client, ClientPlayerEntity player, World world) {
        if (!hasItem(player, Items.LAVA_BUCKET)) {
            state = State.MOVING_TO_CAULDRON;
            return;
        }

        if (!selectItem(client, player, Items.LAVA_BUCKET)) {
            return;
        }

        BlockPos support = targetPos.down();
        if (world.getBlockState(support).isAir()) {
            send(player, "目标下方是空气，无法放置岩浆，停止。");
            state = State.IDLE;
            return;
        }

        BlockHitResult placeHit = new BlockHitResult(Vec3d.ofCenter(support), Direction.UP, support, false);
        client.interactionManager.interactBlock(player, Hand.MAIN_HAND, placeHit);
        player.swingHand(Hand.MAIN_HAND);
        state = State.MINING_OBSIDIAN;
    }

    private void runMineObsidian(MinecraftClient client, ClientPlayerEntity player, World world) {
        BlockState stateAtTarget = world.getBlockState(targetPos);
        Block block = stateAtTarget.getBlock();
        if (block != Blocks.OBSIDIAN) {
            state = State.MOVING_TO_CAULDRON;
            return;
        }

        if (!selectAnyPickaxe(client, player)) {
            send(player, "找不到镐子，停止。");
            state = State.IDLE;
            return;
        }

        client.interactionManager.updateBlockBreakingProgress(targetPos, Direction.UP);
        player.swingHand(Hand.MAIN_HAND);
    }

    private BlockPos findNearestLavaCauldron(ClientPlayerEntity player, World world, int radius) {
        BlockPos origin = player.getBlockPos();
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;

        for (int x = -radius; x <= radius; x++) {
            for (int y = -radius; y <= radius; y++) {
                for (int z = -radius; z <= radius; z++) {
                    BlockPos pos = origin.add(x, y, z);
                    if (!isLavaFilledCauldron(world, pos)) {
                        continue;
                    }
                    double dist = pos.getSquaredDistance(origin);
                    if (dist < bestDistance) {
                        bestDistance = dist;
                        best = pos.toImmutable();
                    }
                }
            }
        }

        return best;
    }

    private boolean isLavaFilledCauldron(World world, BlockPos pos) {
        return pos != null && world.getBlockState(pos).getBlock() == Blocks.LAVA_CAULDRON;
    }

    private boolean selectAnyPickaxe(MinecraftClient client, ClientPlayerEntity player) {
        return selectItem(client, player, Items.NETHERITE_PICKAXE)
                || selectItem(client, player, Items.DIAMOND_PICKAXE)
                || selectItem(client, player, Items.IRON_PICKAXE)
                || selectItem(client, player, Items.GOLDEN_PICKAXE)
                || selectItem(client, player, Items.STONE_PICKAXE)
                || selectItem(client, player, Items.WOODEN_PICKAXE);
    }

    private boolean selectItem(MinecraftClient client, ClientPlayerEntity player, Item item) {
        int inventorySlot = findInventorySlot(player, item);
        if (inventorySlot < 0) {
            return false;
        }

        if (inventorySlot < 9) {
            player.getInventory().selectedSlot = inventorySlot;
            return true;
        }

        int selectedHotbar = player.getInventory().selectedSlot;
        int screenSlot = inventorySlot + PLAYER_SCREEN_MAIN_INV_OFFSET;
        client.interactionManager.clickSlot(player.playerScreenHandler.syncId, screenSlot, selectedHotbar, SlotActionType.SWAP, player);
        player.getInventory().selectedSlot = selectedHotbar;
        return true;
    }

    private int findInventorySlot(ClientPlayerEntity player, Item item) {
        for (int i = 0; i < player.getInventory().size(); i++) {
            if (player.getInventory().getStack(i).isOf(item)) {
                return i;
            }
        }
        return -1;
    }

    private boolean hasItem(ClientPlayerEntity player, Item item) {
        return findInventorySlot(player, item) >= 0;
    }

    private boolean isNear(ClientPlayerEntity player, BlockPos pos, double distance) {
        return player.getPos().squaredDistanceTo(Vec3d.ofCenter(pos)) <= distance * distance;
    }

    private void sendBaritoneGoto(ClientPlayerEntity player, BlockPos pos) {
        sendBaritoneCommand(player, "#goto " + pos.getX() + " " + pos.getY() + " " + pos.getZ());
    }

    private void sendBaritoneCommand(ClientPlayerEntity player, String command) {
        player.networkHandler.sendChatMessage(command);
    }

    private void send(ClientPlayerEntity player, String message) {
        player.sendMessage(Text.literal(PREFIX + message), false);
    }

    private String formatPos(BlockPos pos) {
        return pos.getX() + "," + pos.getY() + "," + pos.getZ();
    }
}
