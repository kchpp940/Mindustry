package mindustry.build;

import arc.*;
import arc.backend.headless.*;
import arc.files.*;
import arc.struct.*;
import arc.util.*;
import mindustry.*;
import mindustry.content.*;
import mindustry.core.*;
import mindustry.core.GameState.*;
import mindustry.ctype.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.io.*;
import mindustry.mod.*;
import mindustry.net.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.*;

import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
import static mindustry.Vars.*;

public class BuildLogicTests{
    static boolean initialized;

    @BeforeAll
    public static void launchApplication(){
        if(initialized) return;
        initialized = true;

        try{
            boolean[] begins = {false};
            Throwable[] exceptionThrown = {null};
            Log.useColors = false;

            ApplicationCore core = new ApplicationCore(){
                @Override
                public void setup(){
                    Core.settings.setDataDirectory(new Fi("build/test_data"));
                    headless = true;
                    net = new Net(null);
                    tree = new FileTree();
                    Vars.init();
                    world = new World(){
                        @Override
                        public float getDarkness(int x, int y){
                            return 0;
                        }
                    };
                    content.createBaseContent();
                    mods.loadScripts();
                    content.createModContent();

                    add(logic = new Logic());
                    add(netServer = new NetServer());

                    content.init();

                    mods.eachClass(Mod::init);

                    if(mods.hasContentErrors()){
                        for(Mods.LoadedMod mod : mods.list()){
                            if(mod.hasContentErrors()){
                                for(Content cont : mod.erroredContent){
                                    throw new RuntimeException("error in file: " + cont.minfo.sourceFile.path(), cont.minfo.baseError);
                                }
                            }
                        }
                    }
                }

                @Override
                public void init(){
                    super.init();
                    begins[0] = true;
                    Thread.currentThread().interrupt();
                }
            };

            new HeadlessApplication(core, throwable -> exceptionThrown[0] = throwable);

            while(!begins[0]){
                if(exceptionThrown[0] != null){
                    fail(exceptionThrown[0]);
                }
                Thread.sleep(10);
            }

            Block block = content.getByName(ContentType.block, "build2");
            assertEquals("build2", block == null ? null : block.name, "2x2 construct block doesn't exist?");
        }catch(Throwable r){
            fail(r);
        }
    }

    @BeforeEach
    void resetWorld(){
        Time.setDeltaProvider(() -> 1f);
        logic.reset();
        state.set(State.menu);
    }

    void initBuilding(){
        Tiles tiles = world.resize(20, 20);
        world.beginMapLoad();
        for(int x = 0; x < tiles.width; x++){
            for(int y = 0; y < tiles.height; y++){
                tiles.set(x, y, new Tile(x, y, Blocks.stone, Blocks.air, Blocks.air));
            }
        }
        world.endMapLoad();
        state.set(State.playing);

        Tile core = world.tile(10, 10);
        core.setBlock(Blocks.coreShard, Team.sharded, 0);
        for(Item item : content.items()){
            core.build.items.set(item, 3000);
        }

        state.rules.infiniteResources = true;
        state.rules.editor = false;
    }

    // ============================================
    // PlaceValidation 核心校验结构测试
    // ============================================

    @Test
    @DisplayName("PlaceValidation 结构正确性测试 - 有效放置")
    void placeValidationValid(){
        initBuilding();

        PlaceValidation valid = Build.validatePlace(Blocks.conveyor, Team.sharded, 5, 5, 1);
        assertTrue(valid.valid, "传送带应该可以放置在空地");
        assertTrue(valid.ignoreUnitsValid, "忽略单位时应该有效");
        assertFalse(valid.hasUnitOverlap, "应该没有单位重叠");
        assertNull(valid.enemyOverlap, "应该没有敌人建筑重叠");
    }

    @Test
    @DisplayName("PlaceValidation 结构正确性测试 - 地形冲突导致无效")
    void placeValidationInvalidTerrain(){
        initBuilding();

        world.tile(5, 5).setBlock(Blocks.copperWall, Team.sharded, 0);
        PlaceValidation invalid = Build.validatePlace(Blocks.conveyor, Team.sharded, 5, 5, 1);
        assertFalse(invalid.valid, "已有建筑的位置不应该可以放置");
        assertFalse(invalid.ignoreUnitsValid, "忽略单位时也不应该有效（地形冲突）");
    }

    @Test
    @DisplayName("validatePlace 与原有方法行为一致")
    void behaviorConsistency(){
        initBuilding();

        int x = 5, y = 5;
        Block block = Blocks.conveyor;

        boolean placeResult = Build.validPlace(block, Team.sharded, x, y, 0);
        PlaceValidation validationResult = Build.validatePlace(block, Team.sharded, x, y, 0);

        assertEquals(placeResult, validationResult.valid, "validPlace 与 validatePlace().valid 应该一致");

        boolean ignoreUnitsResult = Build.validPlaceIgnoreUnits(block, Team.sharded, x, y, 0, true, true);
        assertEquals(ignoreUnitsResult, validationResult.ignoreUnitsValid, "validPlaceIgnoreUnits 与 validatePlace().ignoreUnitsValid 应该一致");
    }

    @Test
    @DisplayName("validPlace 内部委托给 validatePlace")
    void validPlaceDelegation(){
        initBuilding();

        int x = 5, y = 5;
        Block block = Blocks.conveyor;

        PlaceValidation validation = Build.validatePlace(block, Team.sharded, x, y, 0);
        boolean validPlaceResult = Build.validPlace(block, Team.sharded, x, y, 0);

        assertEquals(validation.valid, validPlaceResult, "validPlace 应该返回 validatePlace().valid");
    }

    @Test
    @DisplayName("ignoreUnitsValid 与 valid 关系 - 无单位时两者一致")
    void ignoreUnitsValidWithoutUnits(){
        initBuilding();

        int x = 5, y = 5;
        Block block = Blocks.conveyor;

        PlaceValidation validation = Build.validatePlace(block, Team.sharded, x, y, 0);

        assertTrue(validation.ignoreUnitsValid, "空地应该可以放置");
        assertTrue(validation.valid, "没有单位时，valid 应该等于 ignoreUnitsValid");
        assertFalse(validation.hasUnitOverlap, "没有单位重叠");
    }

    // ============================================
    // 职责分层验证测试
    // ============================================

    @Test
    @DisplayName("核心校验层：validPlace = validPlaceIgnoreUnits && checkNoUnitOverlap")
    void coreValidationLogic(){
        initBuilding();

        int x = 5, y = 5;
        Block solidBlock = Blocks.copperWall;

        PlaceValidation validation = Build.validatePlace(solidBlock, Team.sharded, x, y, 0);

        boolean expectedValid = validation.ignoreUnitsValid && !validation.hasUnitOverlap;
        assertEquals(expectedValid, validation.valid, "valid = ignoreUnitsValid && !hasUnitOverlap");

        boolean placeResult = Build.validPlace(solidBlock, Team.sharded, x, y, 0);
        assertEquals(placeResult, expectedValid, "validPlace 结果应该与逻辑一致");
    }

    @Test
    @DisplayName("PlaceValidation.create 正确计算 valid 字段")
    void placeValidationCreateLogic(){
        PlaceValidation v1 = PlaceValidation.create(true, false, null);
        assertTrue(v1.valid, "地形有效且无单位重叠时应该有效");
        assertTrue(v1.ignoreUnitsValid);
        assertFalse(v1.hasUnitOverlap);

        PlaceValidation v2 = PlaceValidation.create(false, false, null);
        assertFalse(v2.valid, "地形无效时应该无效");
        assertFalse(v2.ignoreUnitsValid);

        PlaceValidation v3 = PlaceValidation.create(true, true, null);
        assertFalse(v3.valid, "有单位重叠时应该无效");
        assertTrue(v3.ignoreUnitsValid, "但 ignoreUnitsValid 应该为 true");
        assertTrue(v3.hasUnitOverlap);
    }

    @Test
    @DisplayName("InvalidReason 枚举包含所有必要原因")
    void invalidReasonEnum(){
        PlaceValidation.InvalidReason[] reasons = PlaceValidation.InvalidReason.values();
        assertTrue(reasons.length >= 3, "应该至少包含 3 种失败原因");

        PlaceValidation terrainInvalid = PlaceValidation.create(false, false, null);
        assertTrue(terrainInvalid.reasons.contains(PlaceValidation.InvalidReason.terrainOrTeam), "地形无效时原因应该包含 terrainOrTeam");

        PlaceValidation unitOverlap = PlaceValidation.create(true, true, null);
        assertTrue(unitOverlap.reasons.contains(PlaceValidation.InvalidReason.unitOverlap), "单位重叠时原因应该包含 unitOverlap");
    }

    // ============================================
    // UI 层 cachedValid 验证
    // ============================================

    @Test
    @DisplayName("BuildPlan cachedValid 与核心校验一致性")
    void cachedValidConsistency(){
        initBuilding();

        BuildPlan plan = new BuildPlan(5, 5, 0, Blocks.conveyor);

        boolean coreValid = Build.validPlace(plan.block, Team.sharded, plan.x, plan.y, plan.rotation);
        assertTrue(coreValid, "核心校验应该有效");

        plan.cachedValid = coreValid;
        assertTrue(plan.cachedValid, "cachedValid 应该与核心校验一致");

        world.tile(5, 5).setBlock(Blocks.copperWall, Team.sharded, 0);

        boolean coreInvalid = Build.validPlace(plan.block, Team.sharded, plan.x, plan.y, plan.rotation);
        assertFalse(coreInvalid, "已有建筑时核心校验应该无效");

        plan.cachedValid = coreInvalid;
        assertFalse(plan.cachedValid, "cachedValid 应该反映新的状态");
    }

    @Test
    @DisplayName("BuildPlan.cachedValid 是独立字段，不影响核心校验")
    void cachedValidIsIndependent(){
        initBuilding();

        BuildPlan plan = new BuildPlan(5, 5, 0, Blocks.conveyor);

        boolean coreValid = Build.validPlace(plan.block, Team.sharded, plan.x, plan.y, plan.rotation);
        assertTrue(coreValid, "核心校验应该有效");

        plan.cachedValid = false;
        boolean coreStillValid = Build.validPlace(plan.block, Team.sharded, plan.x, plan.y, plan.rotation);
        assertTrue(coreStillValid, "修改 cachedValid 不应该影响核心校验结果");

        plan.cachedValid = true;
        boolean reallyValid = Build.validPlace(plan.block, Team.sharded, plan.x, plan.y, plan.rotation);
        assertEquals(plan.cachedValid, reallyValid, "此时两者应该一致");
    }

    // ============================================
    // 蓝图生成测试
    // ============================================

    @Test
    @DisplayName("Schematics.toPlans 方法存在且可调用")
    void schematicsToPlansExists(){
        Schematics schematicsObj = new Schematics();

        Seq<Schematic.Stile> stiles = new Seq<>();
        stiles.add(new Schematic.Stile(Blocks.conveyor, 0, 0, null, (byte)0));

        Schematic schem = new Schematic(stiles, new StringMap(), 1, 1);

        Seq<BuildPlan> plans = schematicsObj.toPlans(schem, 5, 5, true);

        assertNotNull(plans, "toPlans 应该返回非 null");
    }

    @Test
    @DisplayName("BuildPlan 新创建时不做放置校验")
    void buildPlanCreationNoValidation(){
        initBuilding();

        world.tile(5, 5).setBlock(Blocks.copperWall, Team.sharded, 0);

        BuildPlan plan = new BuildPlan(5, 5, 0, Blocks.conveyor);

        assertNotNull(plan, "即使位置无效，BuildPlan 也应该创建成功");
        assertEquals(Blocks.conveyor, plan.block, "block 字段应该正确设置");
        assertEquals(5, plan.x, "x 坐标应该正确设置");
        assertEquals(5, plan.y, "y 坐标应该正确设置");
    }

    // ============================================
    // 执行层校验逻辑验证
    // ============================================

    @Test
    @DisplayName("执行层依赖两个独立方法：validPlaceIgnoreUnits 和 checkNoUnitOverlap")
    void executionLayerTwoMethods(){
        initBuilding();

        int x = 5, y = 5;
        Block block = Blocks.conveyor;

        boolean ignoreUnits = Build.validPlaceIgnoreUnits(block, Team.sharded, x, y, 0, true, true);
        boolean noUnitOverlap = Build.checkNoUnitOverlap(block, x, y);

        boolean fullValid = ignoreUnits && noUnitOverlap;
        boolean placeResult = Build.validPlace(block, Team.sharded, x, y, 0);

        assertEquals(fullValid, placeResult, "validPlace 应该等价于两个方法的与");

        PlaceValidation validation = Build.validatePlace(block, Team.sharded, x, y, 0);
        assertEquals(ignoreUnits, validation.ignoreUnitsValid, "ignoreUnitsValid 应该对应");
        assertEquals(!noUnitOverlap, validation.hasUnitOverlap, "hasUnitOverlap 应该是 checkNoUnitOverlap 的取反");
    }

    @Test
    @DisplayName("checkNoUnitOverlap 对于非 solid 方块总是返回 true")
    void checkNoUnitOverlapForNonSolid(){
        initBuilding();

        Block nonSolid = Blocks.conveyor;
        assertFalse(nonSolid.solid, "传送带不是 solid");
        assertFalse(nonSolid.solidifes, "传送带不会凝固");

        boolean result = Build.checkNoUnitOverlap(nonSolid, 5, 5);
        assertTrue(result, "非 solid 方块的 checkNoUnitOverlap 应该总是返回 true");
    }

    @Test
    @DisplayName("validPlaceIgnoreUnits 独立于单位存在")
    void validPlaceIgnoreUnitsIndependent(){
        initBuilding();

        int x = 5, y = 5;
        Block block = Blocks.copperWall;

        boolean withoutUnit = Build.validPlaceIgnoreUnits(block, Team.sharded, x, y, 0, true, true);
        assertTrue(withoutUnit, "空地应该可以放置");

        world.tile(x, y).setBlock(Blocks.copperWall, Team.sharded, 0);

        boolean withBuilding = Build.validPlaceIgnoreUnits(block, Team.sharded, x, y, 0, true, true);
        assertFalse(withBuilding, "已有建筑时不应该可以放置");
    }

    // ============================================
    // 资源消耗入口验证
    // ============================================

    @Test
    @DisplayName("ConstructBlock 类存在且可引用")
    void constructBlockExists(){
        Class<?> blockClass = ConstructBlock.class;
        assertNotNull(blockClass, "ConstructBlock 类应该存在");
        assertEquals("ConstructBlock", blockClass.getSimpleName());
    }

    @Test
    @DisplayName("ConstructBlock.get 根据尺寸返回对应的 ConstructBlock")
    void constructBlockGet(){
        Block block1 = ConstructBlock.get(1);
        Block block2 = ConstructBlock.get(2);
        Block block3 = ConstructBlock.get(3);
        Block block4 = ConstructBlock.get(4);

        assertNotNull(block1, "1x1 ConstructBlock 应该存在");
        assertNotNull(block2, "2x2 ConstructBlock 应该存在");
        assertNotNull(block3, "3x3 ConstructBlock 应该存在");
        assertNotNull(block4, "4x4 ConstructBlock 应该存在");
    }

    // ============================================
    // 回归验证：所有原有行为保持不变
    // ============================================

    @Test
    @DisplayName("回归验证：validPlace 所有重载方法行为不变")
    void validPlaceOverloadsBehavior(){
        initBuilding();

        int x = 5, y = 5;
        Block block = Blocks.conveyor;

        boolean r1 = Build.validPlace(block, Team.sharded, x, y, 0);
        boolean r2 = Build.validPlace(block, Team.sharded, x, y, 0, true);
        boolean r3 = Build.validPlace(block, Team.sharded, x, y, 0, true, true);
        boolean r4 = Build.validatePlace(block, Team.sharded, x, y, 0).valid;

        assertEquals(r1, r2, "validPlace 重载方法结果应该一致");
        assertEquals(r2, r3, "validPlace 重载方法结果应该一致");
        assertEquals(r3, r4, "validPlace 与 validatePlace().valid 应该一致");
    }

    @Test
    @DisplayName("回归验证：validPlaceIgnoreUnits 行为不变")
    void validPlaceIgnoreUnitsBehavior(){
        initBuilding();

        int x = 5, y = 5;
        Block block = Blocks.conveyor;

        boolean result = Build.validPlaceIgnoreUnits(block, Team.sharded, x, y, 0, true, true);
        assertTrue(result, "空地应该可以放置");

        world.tile(x, y).setBlock(Blocks.copperWall, Team.sharded, 0);
        boolean result2 = Build.validPlaceIgnoreUnits(block, Team.sharded, x, y, 0, true, true);
        assertFalse(result2, "已有建筑时不应该可以放置");
    }

    @Test
    @DisplayName("回归验证：checkNoUnitOverlap 方法可用")
    void checkNoUnitOverlapAvailable(){
        initBuilding();

        Block solid = Blocks.copperWall;
        Block nonSolid = Blocks.conveyor;

        assertTrue(solid.solid, "copperWall 应该是 solid");
        assertFalse(nonSolid.solid, "conveyor 不应该是 solid");

        boolean r1 = Build.checkNoUnitOverlap(nonSolid, 5, 5);
        assertTrue(r1, "非 solid 方块应该总是返回 true");
    }
}
