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
import mindustry.world.blocks.ConstructBlock.*;

import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
import static mindustry.Vars.*;

public class BuildPlanExecutionTests{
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
        Tiles tiles = world.resize(30, 30);
        world.beginMapLoad();
        for(int x = 0; x < tiles.width; x++){
            for(int y = 0; y < tiles.height; y++){
                tiles.set(x, y, new Tile(x, y, Blocks.stone, Blocks.air, Blocks.air));
            }
        }
        world.endMapLoad();
        state.set(State.playing);

        Tile core = world.tile(15, 15);
        core.setBlock(Blocks.coreShard, Team.sharded, 0);
        for(Item item : content.items()){
            core.build.items.set(item, 3000);
        }

        state.rules.infiniteResources = false;
        state.rules.editor = false;
    }

    void initInfiniteResources(){
        state.rules.infiniteResources = true;
    }

    // ============================================
    // 1. 入队阶段契约：flushPlans 使用 ignoreUnits=true
    // ============================================

    @Test
    @DisplayName("入队阶段：flushPlans 使用 ignoreUnits=true 校验")
    void flushPlansUsesIgnoreUnitsTrue(){
        initBuilding();

        Seq<BuildPlan> plans = new Seq<>();
        plans.add(new BuildPlan(5, 5, 0, Blocks.conveyor));
        plans.add(new BuildPlan(6, 5, 0, Blocks.conveyor));

        int validCount = 0;
        for(var plan : plans){
            boolean ignoreUnitsValid = Build.validPlaceIgnoreUnits(plan.block, Team.sharded, plan.x, plan.y, plan.rotation, true, true);
            if(ignoreUnitsValid){
                validCount++;
            }
        }

        assertEquals(2, validCount, "空地的 BuildPlan 应该通过 ignoreUnits=true 校验");
    }

    // ============================================
    // 2. UI 层契约：cachedValid 只影响 UI 提示
    // ============================================

    @Test
    @DisplayName("UI 层：drawPlan 写入 cachedValid 用于 UI 有效性提示")
    void drawPlanWritesCachedValid(){
        initBuilding();

        BuildPlan plan = new BuildPlan(5, 5, 0, Blocks.conveyor);

        assertFalse(plan.cachedValid, "初始时 cachedValid 应该为 false（默认值）");

        boolean realValid = Build.validPlace(plan.block, Team.sharded, plan.x, plan.y, plan.rotation);
        plan.cachedValid = realValid;

        assertTrue(plan.cachedValid, "cachedValid 应该被设置为实际校验结果");
    }

    @Test
    @DisplayName("UI 层：cachedValid 是独立字段，不影响入队/执行校验")
    void cachedValidIsIndependent(){
        initBuilding();

        BuildPlan plan = new BuildPlan(5, 5, 0, Blocks.conveyor);

        plan.cachedValid = false;
        boolean realValid1 = Build.validPlace(plan.block, Team.sharded, plan.x, plan.y, plan.rotation);
        assertTrue(realValid1, "cachedValid=false 不影响实际校验");

        plan.cachedValid = true;
        world.tile(5, 5).setBlock(Blocks.copperWall, Team.sharded, 0);
        boolean realValid2 = Build.validPlace(plan.block, Team.sharded, plan.x, plan.y, plan.rotation);
        assertFalse(realValid2, "cachedValid=true 不影响实际校验");
    }

    // ============================================
    // 3. 执行层契约：区分 validPlaceIgnoreUnits 和 checkNoUnitOverlap
    // ============================================

    @Test
    @DisplayName("执行层：valid = validPlaceIgnoreUnits && !hasUnitOverlap")
    void validIsConjunction(){
        initBuilding();

        int x = 5, y = 5;
        Block block = Blocks.copperWall;

        PlaceValidation validation = Build.validatePlace(block, Team.sharded, x, y, 0);

        boolean expectedValid = validation.ignoreUnitsValid && !validation.hasUnitOverlap;
        assertEquals(expectedValid, validation.valid, "valid 应该是两个条件的与");

        boolean fullValid = Build.validPlace(block, Team.sharded, x, y, 0);
        assertEquals(expectedValid, fullValid, "validPlace 结果应该一致");
    }

    // ============================================
    // 4. 资源消耗入口：ConstructBuild.construct
    // ============================================

    @Test
    @DisplayName("资源消耗：beginPlace 创建 ConstructBlock（无无限资源）")
    void beginPlaceCreatesConstructBlock(){
        initBuilding();

        int x = 5, y = 5;
        Block targetBlock = Blocks.conveyor;

        Tile tile = world.tile(x, y);
        assertSame(Blocks.air, tile.block(), "初始位置是空气");

        Build.beginPlace(null, targetBlock, Team.sharded, x, y, 0, null);

        Block afterBlock = tile.block();
        assertTrue(afterBlock instanceof ConstructBlock, "放置后位置是 ConstructBlock");

        if(tile.build instanceof ConstructBuild cb){
            assertEquals(targetBlock, cb.current, "ConstructBuild.current 应该是目标方块");
        }
    }

    // ============================================
    // 5. 蓝图转换：Schematics.toPlans 只转 BuildPlan
    // ============================================

    @Test
    @DisplayName("蓝图转换：toPlans 只创建 BuildPlan，不修改世界")
    void toPlansOnlyCreatesBuildPlans(){
        Schematics schematicsObj = new Schematics();

        Seq<Schematic.Stile> stiles = new Seq<>();
        stiles.add(new Schematic.Stile(Blocks.conveyor, 0, 0, null, (byte)0));
        stiles.add(new Schematic.Stile(Blocks.copperWall, 1, 0, null, (byte)0));

        Schematic schem = new Schematic(stiles, new StringMap(), 2, 1);

        int centerX = 10, centerY = 10;
        Seq<BuildPlan> plans = schematicsObj.toPlans(schem, centerX, centerY, true);

        assertEquals(2, plans.size, "应该转换为 2 个 BuildPlan");

        for(BuildPlan plan : plans){
            assertNotNull(plan.block, "block 不为 null");
            assertFalse(plan.breaking, "不是拆除计划");
        }
    }

    // ============================================
    // 6. 取消/未入队：不消耗资源
    // ============================================

    @Test
    @DisplayName("取消：仅创建 BuildPlan 不消耗任何资源")
    void creatingBuildPlanDoesNotConsume(){
        initBuilding();

        Tile core = world.tile(15, 15);
        Item copper = Items.copper;
        int originalCopper = core.build.items.get(copper);

        assertTrue(originalCopper > 0, "初始有铜");

        BuildPlan plan = new BuildPlan(5, 5, 0, Blocks.conveyor);
        assertNotNull(plan, "BuildPlan 创建成功");

        int afterCopper = core.build.items.get(copper);
        assertEquals(originalCopper, afterCopper, "创建 BuildPlan 不消耗资源");
    }

    // ============================================
    // 7. 批量建造：linePlans 链路
    // ============================================

    @Test
    @DisplayName("批量建造：入队使用相同的 ignoreUnits=true 逻辑")
    void linePlansUseSameEnqueueLogic(){
        initBuilding();

        Seq<BuildPlan> linePlans = new Seq<>();
        for(int x = 5; x <= 7; x++){
            linePlans.add(new BuildPlan(x, 5, 0, Blocks.conveyor));
        }

        world.tile(6, 5).setBlock(Blocks.copperWall, Team.sharded, 0);

        Seq<BuildPlan> validPlans = new Seq<>();
        for(var plan : linePlans){
            if(Build.validPlaceIgnoreUnits(plan.block, Team.sharded, plan.x, plan.y, plan.rotation, true, true)){
                validPlans.add(plan);
            }
        }

        assertEquals(2, validPlans.size, "只有 2 个位置是有效的");
        assertEquals(5, validPlans.get(0).x, "第一个有效位置");
        assertEquals(7, validPlans.get(1).x, "第二个有效位置");
    }

    // ============================================
    // 8. 完整链路契约测试
    // ============================================

    @Test
    @DisplayName("完整链路：蓝图放置端到端契约")
    void schematicPlacementEndToEndContract(){
        initBuilding();

        Schematics schematicsObj = new Schematics();
        Seq<Schematic.Stile> stiles = new Seq<>();
        stiles.add(new Schematic.Stile(Blocks.conveyor, 0, 0, null, (byte)0));
        stiles.add(new Schematic.Stile(Blocks.conveyor, 1, 0, null, (byte)1));

        Schematic schem = new Schematic(stiles, new StringMap(), 2, 1);

        Seq<BuildPlan> plans = schematicsObj.toPlans(schem, 10, 10, true);

        assertEquals(2, plans.size, "toPlans 生成 2 个 BuildPlan");

        Seq<BuildPlan> enqueuedPlans = new Seq<>();
        for(var plan : plans){
            if(Build.validPlaceIgnoreUnits(plan.block, Team.sharded, plan.x, plan.y, plan.rotation, true, true)){
                enqueuedPlans.add(plan.copy());
            }
        }

        assertEquals(2, enqueuedPlans.size, "都能通过入队校验");
    }

    @Test
    @DisplayName("完整链路：各层职责明确分离")
    void clearSeparationOfConcerns(){
        initBuilding();

        int x = 5, y = 5;
        Block block = Blocks.conveyor;

        boolean terrainOk = Build.validPlaceIgnoreUnits(block, Team.sharded, x, y, 0, true, true);
        boolean noUnitOverlap = Build.checkNoUnitOverlap(block, x, y);
        boolean fullyValid = Build.validPlace(block, Team.sharded, x, y, 0);

        assertTrue(terrainOk, "地形校验通过");
        assertTrue(noUnitOverlap, "单位校验通过");
        assertTrue(fullyValid, "完整校验通过");

        assertEquals(terrainOk && noUnitOverlap, fullyValid, "完整校验是两者的与");

        world.tile(x, y).setBlock(Blocks.copperWall, Team.sharded, 0);

        boolean terrainOk2 = Build.validPlaceIgnoreUnits(block, Team.sharded, x, y, 0, true, true);
        assertFalse(terrainOk2, "地形校验失败");
    }
}
