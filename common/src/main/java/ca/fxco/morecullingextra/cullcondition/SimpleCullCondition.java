package ca.fxco.morecullingextra.cullcondition;

import ca.fxco.moreculling.api.blockstate.MoreStateCulling;
import ca.fxco.moreculling.api.blockstate.StateCullingShapeCache;
import com.google.gson.JsonPrimitive;
import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.objects.Object2ByteLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.*;
import java.util.function.Predicate;

public class SimpleCullCondition implements CullCondition {

    @FunctionalInterface
    private interface BlockTest {
        boolean test(BlockPos blockPos, BlockState sideState, Direction direction, BlockGetter getter);
    }

    private record ShapePairKey(VoxelShape first, VoxelShape second) {}

    private static final ThreadLocal<Object2ByteLinkedOpenHashMap<ShapePairKey>> OCCLUSION_CACHE =
            ThreadLocal.withInitial(() -> new Object2ByteLinkedOpenHashMap<>(256));

    private final BlockTest blockTest;
    public final ConditionalCullCheck cullTest;

    public SimpleCullCondition(List<String> blocksStr, String type, List<String> directionsString,
                               List<String> cullFaces, boolean cull, boolean ignoreShape) {
        ReferenceOpenHashSet<Block> blocks = new ReferenceOpenHashSet<>();
        Reference2ReferenceOpenHashMap<Block, Predicate<BlockState>> propertiesMap
                = new Reference2ReferenceOpenHashMap<>();
        boolean hasProperties = false;
        for (String blockId : blocksStr) {
            String[] parts = blockId.split(":");
            ResourceLocation blockLocation = null;
            int propertiesStart;
            if (parts.length == 1 || parts[1].contains("=")) {
                blockLocation = ResourceLocation.withDefaultNamespace(parts[0]);
                propertiesStart = 1;
            } else {
                blockLocation = ResourceLocation.fromNamespaceAndPath(parts[0], parts[1]);
                propertiesStart = 2;
            }
            Block block = BuiltInRegistries.BLOCK.get(blockLocation);
            blocks.add(block);
            if (parts.length == propertiesStart) {
                continue;
            }
            hasProperties = true;
            if (parts.length - propertiesStart == 1) {
                propertiesMap.put(block, parsePropertyPredicate(block, parts[propertiesStart].split("=")));
            } else {
                for (int j = propertiesStart; j < parts.length; j++) {
                    propertiesMap.put(block, parsePropertyPredicate(block, parts[j].split("=")));
                }
            }
        }
        Predicate<BlockState> statePredicate;
        if (!hasProperties) {
            if (blocks.size() == 1) {
                Block block = blocks.toArray(Block[]::new)[0];
                statePredicate = state -> state.getBlock() == block;
            } else {
                blocks.trim();
                statePredicate = state -> blocks.contains(state.getBlock());
            }
        } else {
            if (blocks.size() == 1) {
                Block block = blocks.toArray(Block[]::new)[0];
                Predicate<BlockState> predicate = propertiesMap.get(block);
                statePredicate = state -> state.getBlock() == block && predicate.test(state);
            } else {
                blocks.trim();
                statePredicate = state -> {
                    Predicate<BlockState> predicate = propertiesMap.get(state.getBlock());
                    return predicate != null && predicate.test(state);
                };
            }
        }


        BlockTest tempTest;
        if (directionsString.isEmpty()) {
            if (type.equals("NONE")) {
                tempTest = (thisPos, sideState,
                             direction, blockGetter) -> !statePredicate.test(sideState);
            } else {
                tempTest = (thisPos, sideState,
                             direction, blockGetter) -> statePredicate.test(sideState);
            }
        } else {
            ReferenceOpenHashSet<Direction> directions = new ReferenceOpenHashSet<>();
            for (String direction : directionsString) {
                directions.add(Direction.valueOf(direction.toUpperCase()));
            }
            directions.trim();

            tempTest = switch (type) {
                case "OR" -> (thisPos, sideState, direction, blockGetter) -> {
                    for (Direction dir : directions) {
                        if (statePredicate.test(blockGetter.getBlockState(thisPos.relative(dir)))) {
                            return true;
                        }
                    }
                    return false;
                };
                case "AND" -> (thisPos, sideState, direction, blockGetter) -> {
                    for (Direction dir : directions) {
                        if (!statePredicate.test(blockGetter.getBlockState(thisPos.relative(dir)))) {
                            return false;
                        }
                    }

                    return true;
                };
                default -> (thisPos, sideState, direction, blockGetter) -> {
                    for (Direction dir : directions) {
                        if (statePredicate.test(blockGetter.getBlockState(thisPos.relative(dir)))) {
                            return false;
                        }
                    }

                    return true;
                };
            };
        }

        if (!cullFaces.isEmpty()) {
            ReferenceOpenHashSet<Direction> directions = new ReferenceOpenHashSet<>();
            for (String direction : cullFaces) {
                directions.add(Direction.valueOf(direction.toUpperCase()));
            }
            directions.trim();

            blockTest = (blockPos, state, direction, blockGetter) ->
                    directions.contains(direction) && tempTest.test(blockPos, state, direction, blockGetter);
        } else {
            blockTest = tempTest;
        }
        if (ignoreShape) {
            cullTest = ((thisState, sideState, world,
                         thisPos, side, sidePos) -> !cull);
        } else if (cull) {
            cullTest = (SimpleCullCondition::shouldDrawSideCulling);
        } else {
            cullTest = (thisState, sideState, world,
                        thisPos, side, sidePos) -> true;
        }
    }

    public static Predicate<BlockState> parsePropertyPredicate(Block block, String[] propertyStr) {
        Property<?> property = block.getStateDefinition().getProperty(propertyStr[0]);
        String[] valuesStr = propertyStr[1].split(",");
        if (valuesStr.length == 1) {
            Optional<?> optionalValue = property.getValue(valuesStr[0]);
            if (optionalValue.isPresent()) {
                var value = optionalValue.get();
                return state -> state.getValue(property) == value;
            }
        }
        ReferenceOpenHashSet<Object> propertyValues = new ReferenceOpenHashSet<>();
        for (String s : valuesStr) {
            Optional<?> optionalValue = property.getValue(s);
            optionalValue.ifPresent(propertyValues::add);
        }

        propertyValues.trim();
        return state -> propertyValues.contains(state.getValue(property));
    }

    @Override
    public boolean test(BlockPos thisPos, BlockState sideState, Direction direction, BlockGetter getter) {
        return blockTest.test(thisPos, sideState, direction, getter);
    }

    @Override
    public boolean shouldCull(BlockState thisState, BlockState sideState, BlockGetter world,
                              BlockPos thisPos, Direction side, BlockPos sidePos) {
        return cullTest.test(thisState, sideState, world, thisPos, side, sidePos);
    }


    public static boolean shouldDrawSideCulling(BlockState thisState, BlockState sideState,
                                                BlockGetter world, BlockPos thisPos, Direction side,
                                                BlockPos sidePos) {
        if (thisState.skipRendering(sideState, side)) {
            return false;
        }
        if (((MoreStateCulling) thisState).moreculling$usesCustomShouldDrawFace()) {
            Optional<Boolean> shouldDrawFace = ((MoreStateCulling) thisState).moreculling$customShouldDrawFace(
                    world, sideState, thisPos, sidePos, side
            );
            if (shouldDrawFace.isPresent()) {
                return shouldDrawFace.get();
            }
        }

        //TODO make it public
        return shouldDrawFace(world, thisState, sideState, thisPos, sidePos, side);
    }


    private static boolean shouldDrawFace(BlockGetter world, BlockState thisState, BlockState sideState,
                                          BlockPos thisPos, BlockPos sidePos, Direction side) {
        if (((MoreStateCulling) sideState).moreculling$cantCullAgainst(side)) {
            return true; // Check if we can cull against this block
        }
        Direction opposite = side.getOpposite();
        VoxelShape sideShape = ((StateCullingShapeCache) sideState).moreculling$getFaceCullingShape(opposite);

        if (sideShape == Shapes.block()) {
            return false;
        }

        VoxelShape thisShape = ((StateCullingShapeCache) thisState).moreculling$getFaceCullingShape(side);
        if (thisShape == Shapes.empty() || sideShape == Shapes.empty()) { // It this shape is empty
            return true; // Face should be drawn if the side face is empty
        }

        ShapePairKey shapePairKey = new ShapePairKey(
                thisShape,
                sideShape
        );
        Object2ByteLinkedOpenHashMap<ShapePairKey> object2ByteLinkedOpenHashMap = OCCLUSION_CACHE.get();
        byte b = object2ByteLinkedOpenHashMap.getAndMoveToFirst(shapePairKey);
        if (b != 127) {
            return b != 0;
        }
        boolean bl = Shapes.joinIsNotEmpty(thisShape, sideShape, BooleanOp.ONLY_FIRST);
        if (object2ByteLinkedOpenHashMap.size() == 256) {
            object2ByteLinkedOpenHashMap.removeLastByte();
        }
        object2ByteLinkedOpenHashMap.putAndMoveToFirst(shapePairKey, (byte) (bl ? 1 : 0));
        return bl;
    }
}
