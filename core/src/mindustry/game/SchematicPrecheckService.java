package mindustry.game;

import arc.math.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.*;
import mindustry.world.blocks.storage.*;

import mindustry.world.blocks.ConstructBlock.*;
import static mindustry.Vars.*;

/**
 * 蓝图预检服务。
 * 
 * 实现的检查项（与原有建造流程一致）：
 * - 资源检查：检查核心资源是否足够
 * - 科技检查：检查方块科技是否已解锁（基于 unlockedNowHost）
 * - 放置检查：与 flushPlans 中的 validPlace 一致
 *   - 地形兼容性（canPlaceOn）
 *   - 方块占用（已有不可替换的方块）
 *   - 核心保护范围
 *   - 战争迷雾
 *   - 环境限制
 * 
 * 未实现的检查项（不伪装支持）：
 * - 建造工具/单位要求：需要特定建造单位
 * - 建造耗时：建造需要时间
 * - 电力检查：建筑放置后的电力网络依赖
 * - 液体检查：液体管道连接和依赖
 * - 物品输入断链：传送带和工厂的物品流动依赖
 * - 多块建筑的完整边界检查
 * 
 * 这些复杂依赖关系在实际建造时由原有的游戏逻辑处理，
 * 预检只做快速、确定、无副作用的检查。
 */
public class SchematicPrecheckService{

    public SchematicCheckResult checkPlans(Seq<BuildPlan> plans, Team team, @Nullable Building core){
        SchematicCheckResult result = new SchematicCheckResult();
        result.core = (core instanceof CoreBlock.CoreBuild cb) ? cb : null;

        ItemSeq remainingResources = new ItemSeq();
        if(core != null && core.items != null){
            for(Item item : content.items()){
                remainingResources.set(item, core.items.get(item));
            }
        }

        boolean infiniteResources = state.rules.infiniteResources || team.rules().infiniteResources;

        for(BuildPlan plan : plans){
            if(plan == null || plan.block == null) continue;

            PlacementCheckResult checkResult = new PlacementCheckResult(plan);

            checkTechnology(plan, checkResult);

            checkPlacement(plan, team, checkResult);

            if(!infiniteResources && result.core != null){
                checkResources(plan, remainingResources, checkResult);
            }

            result.addResult(checkResult);
        }

        result.calculateStats();
        return result;
    }

    public void checkTechnology(BuildPlan plan, PlacementCheckResult result){
        if(plan.block == null) return;

        if(!plan.block.unlockedNowHost()){
            result.addIssue(PlacementCheckType.lockedTechnology, plan.block);
        }
    }

    public void checkResources(BuildPlan plan, ItemSeq remainingResources, PlacementCheckResult result){
        if(plan.block == null || plan.block.requirements == null) return;

        float costMultiplier = state.rules.buildCostMultiplier;

        for(ItemStack stack : plan.block.requirements){
            int needed = Mathf.round(stack.amount * costMultiplier);
            if(needed > 0 && remainingResources.get(stack.item) < needed){
                result.addIssue(PlacementCheckType.insufficientResources, stack);
            }
        }

        if(!result.hasIssue(PlacementCheckType.insufficientResources)){
            for(ItemStack stack : plan.block.requirements){
                int needed = Mathf.round(stack.amount * costMultiplier);
                remainingResources.add(stack.item, -needed);
            }
        }
    }

    public void checkPlacement(BuildPlan plan, Team team, PlacementCheckResult result){
        if(plan.block == null) return;

        Block type = plan.block;
        int x = plan.x;
        int y = plan.y;
        int rotation = plan.rotation;

        boolean valid = Build.validPlaceIgnoreUnits(type, team, x, y, rotation, true, true);

        if(!valid){
            diagnosePlacementIssue(type, team, x, y, rotation, result);
        }
    }

    private void diagnosePlacementIssue(Block type, Team team, int x, int y, int rotation, PlacementCheckResult result){
        Tile tile = world.tile(x, y);

        if(tile == null){
            result.addIssue(PlacementCheckType.terrainConflict);
            return;
        }

        if(!type.canPlaceOn(tile, team, rotation)){
            result.addIssue(PlacementCheckType.terrainConflict);
            return;
        }

        Block existing = tile.block();
        if(existing != null && existing != Blocks.air){
            if(!type.canReplace(existing)){
                if(!(tile.build instanceof ConstructBuild cons && cons.current == type)){
                    result.addIssue(PlacementCheckType.blockOccupied);
                    return;
                }
            }
        }

        if(type.requiresWater){
            if(tile.floor().liquidDrop != Liquids.water && tile.overlay().liquidDrop != Liquids.water){
                result.addIssue(PlacementCheckType.terrainConflict);
                return;
            }
        }

        if(!type.requiresWater && !type.placeableLiquid && !type.floating){
            if(tile.floor().isDeep()){
                result.addIssue(PlacementCheckType.terrainConflict);
                return;
            }
        }

        result.addIssue(PlacementCheckType.terrainConflict);
    }

    public boolean canSkipPrecheck(){
        return state.isEditor() || state.rules.infiniteResources;
    }
}
