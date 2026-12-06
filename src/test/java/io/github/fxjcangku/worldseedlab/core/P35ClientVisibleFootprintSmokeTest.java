package io.github.fxjcangku.worldseedlab.core;

import io.github.fxjcangku.worldseedlab.core.compatibility.StructureObservation.ChunkBounds;
import io.github.fxjcangku.worldseedlab.core.geometry.ClientVisibleDesertPyramidRaster;
import io.github.fxjcangku.worldseedlab.core.geometry.StructureFootprintInverter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * P3.5 纯 Java 正反例 客户端可见方块栅格完整性 材料指纹 外侧空气和来源隔离
 */
public final class P35ClientVisibleFootprintSmokeTest {
    private static final String WORLD = "a".repeat(64);
    private static final String DIM = "minecraft:overworld";
    private static final String SET = "minecraft:desert_pyramids";
    private static final String STRUCTURE = "minecraft:desert_pyramid";
    private static final int Y = 80;

    private P35ClientVisibleFootprintSmokeTest() {}

    public static void main(String[] args) throws Exception {
        for (var version : List.of("26.2", "26.3")) {
            var scope = new ClientVisibleDesertPyramidRaster.Scope(WORLD, version, DIM);
            var footprint = new StructureFootprintInverter.BlockBounds(-319,-511,-299,-491);
            byte[] cells = synthetic(footprint, Y, Y+31);
            var raster = new ClientVisibleDesertPyramidRaster(
                    scope, footprint, Y, Y+31, cells);
            var accepted = raster.audit();
            check(accepted.completeVisiblePerimeter(),
                    "完整四侧露天墙体与纹饰必须通过合成轮廓自检 "+accepted.reason());
            check(accepted.westEdge()==21 && accepted.eastEdge()==21
                    && accepted.northEdge()==21 && accepted.southEdge()==21,
                    "每边应有 21 格被实际读取的可见边界");
            var calibration = StructureFootprintInverter.Calibration.fromControlled(
                    "control_2731",version,DIM,SET,STRUCTURE,"north",
                    footprint,-20,-32,0);
            var inferred = raster.inferCalibratedHypotheses(List.of(calibration));
            check(inferred.possibleChunkCount()==1 && inferred.alternatives().equals(
                    List.of(new ChunkBounds(-20,-32,-20,-32))),
                    "客户端足迹必须得到离散的正确负坐标");
            var paddedRoi = new StructureFootprintInverter.BlockBounds(
                    footprint.minX()-4,footprint.minZ()-4,
                    footprint.maxX()+4,footprint.maxZ()+4);
            var padded = new ClientVisibleDesertPyramidRaster(
                    scope,paddedRoi,Y,Y+31,synthetic(paddedRoi,footprint,Y,Y+31));
            check(padded.audit().completeVisiblePerimeter()
                            && padded.audit().matchedFootprints()==1
                            && padded.discoveredFootprint().equals(footprint),
                    "29x29 已授权范围必须从可见 BlockState 中发现唯一真实 21x21 边界");
            check(padded.inferCalibratedHypotheses(List.of(calibration))
                            .alternatives().equals(inferred.alternatives()),
                    "扩大玩家手动 ROI 不能改变从可见建筑推导的精确起点");
            var blank = new ClientVisibleDesertPyramidRaster(
                    scope,paddedRoi,Y,Y+31,new byte[padded.rasterSize()]);
            check(!blank.audit().completeVisiblePerimeter()
                            && blank.audit().matchedFootprints()==0,
                    "不能把较大的授权框本身当作真实神殿轮廓");
            var alternative = StructureFootprintInverter.Calibration.fromControlled(
                    "control_second",version,DIM,SET,STRUCTURE,"west",
                    new StructureFootprintInverter.BlockBounds(-383,-511,-363,-491),
                    -20,-32,0);
            var many = raster.inferCalibratedHypotheses(List.of(calibration,alternative));
            check(many.possibleChunkCount()==2 && many.envelopeContainsFalsePositions(),
                    "两个朝向产生稀疏起点并集 不能把包络缺口变成合法起点");
            check(many.alternatives().stream().noneMatch(c -> c.contains(-18,-32)),
                    "包络中间空白位置不能获得 StructureStart 资格");

            Path archive = Files.createTempFile("wsl-p35-client-", ".properties");
            try {
                Files.writeString(archive,raster.encode());
                var replay = ClientVisibleDesertPyramidRaster.read(archive);
                check(replay.rasterSize()==raster.rasterSize()
                                && replay.audit().completeVisiblePerimeter()
                                && replay.scope().equals(scope),
                        "本地原始 CLIENT_OBSERVED 栅格往返读取不一致");
                check(!raster.encode().contains("StructureStart")
                                && !raster.encode().contains("seed="),
                        "客户端取证不能伪造服务端生成起点与 Seed");
                Files.writeString(archive,raster.encode().replace(
                        "origin=CLIENT_OBSERVED_BLOCK_STATES",
                        "origin=CONTROL_WORLD_OBSERVED"));
                expectIo(() -> ClientVisibleDesertPyramidRaster.read(archive),
                        "服务端证据不得冒充客户端原始可见方块");
                Files.writeString(archive,raster.encode().replace(
                        "naturalOrigin=UNKNOWN","naturalOrigin=VERIFIED"));
                expectIo(() -> ClientVisibleDesertPyramidRaster.read(archive),
                        "客户端不能自行认证自然来源");
            } finally {
                Files.deleteIfExists(archive);
            }

            byte[] exteriorSand = cells.clone();
            for(int z=footprint.minZ();z<=footprint.maxZ();z++) {
                exteriorSand[ClientVisibleDesertPyramidRaster.index(
                        footprint.minX()-1,Y,z,footprint,Y,Y+31)] =
                        ClientVisibleDesertPyramidRaster.OTHER;
                exteriorSand[ClientVisibleDesertPyramidRaster.index(
                        footprint.maxX()+1,Y,z,footprint,Y,Y+31)] =
                        ClientVisibleDesertPyramidRaster.OTHER;
            }
            for(int x=footprint.minX();x<=footprint.maxX();x++) {
                exteriorSand[ClientVisibleDesertPyramidRaster.index(
                        x,Y,footprint.minZ()-1,footprint,Y,Y+31)] =
                        ClientVisibleDesertPyramidRaster.OTHER;
                exteriorSand[ClientVisibleDesertPyramidRaster.index(
                        x,Y,footprint.maxZ()+1,footprint,Y,Y+31)] =
                        ClientVisibleDesertPyramidRaster.OTHER;
            }
            var partlySand = new ClientVisibleDesertPyramidRaster(
                    scope,footprint,Y,Y+31,exteriorSand);
            check(partlySand.audit().completeVisiblePerimeter()
                            && partlySand.audit().westEdge()==21,
                    "真实沙地同高度遮住建筑地基不能误判完整露天轮廓缺失");
            byte[] singleBrokenCell = cells.clone();
            singleBrokenCell[ClientVisibleDesertPyramidRaster.index(
                    footprint.minX(),Y,footprint.minZ()+2,footprint,Y,Y+31)]
                    = ClientVisibleDesertPyramidRaster.AIR;
            var oneBroken = new ClientVisibleDesertPyramidRaster(
                    scope,footprint,Y,Y+31,singleBrokenCell);
            check(!oneBroken.audit().completeVisiblePerimeter(),
                    "单列边沿缺损 20 比 21 不满足完整轮廓 必须失败关闭");
            expectReject(() -> oneBroken.inferCalibratedHypotheses(List.of(calibration)),
                    "单列损坏不得产生低 48 几何约束");
            byte[] missingEast = cells.clone();
            for (int z=footprint.minZ(); z<=footprint.maxZ();z++) {
                for (int y=Y;y<=Y+31;y++) {
                    missingEast[ClientVisibleDesertPyramidRaster.index(
                            footprint.maxX()+1,y,z,footprint,Y,Y+31)] =
                            ClientVisibleDesertPyramidRaster.OTHER;
                }
            }
            var blocked = new ClientVisibleDesertPyramidRaster(
                    scope,footprint,Y,Y+31,missingEast);
            check(!blocked.audit().completeVisiblePerimeter()
                            && blocked.audit().eastEdge()==0,
                    "建筑东面被泥土遮挡应拒绝推导");
            expectReject(() -> blocked.inferCalibratedHypotheses(List.of(calibration)),
                    "遮挡不能被上游误升为起点候选");
            byte[] lost = cells.clone();
            lost[0] = -1;
            expectReject(() -> new ClientVisibleDesertPyramidRaster(
                    scope,footprint,Y,Y+31,lost), "未加载方块不得默认为空气");
            expectReject(() -> new ClientVisibleDesertPyramidRaster(
                    scope,footprint,Y,Y+31,new byte[cells.length-1]),
                    "区块未完整读取不能伪装完整区域");
            byte[] fake = cells.clone();
            for(int x=footprint.minX();x<=footprint.maxX();x++) {
                for(int z=footprint.minZ();z<=footprint.maxZ();z++) {
                    for(int y=Y;y<=Y+31;y++) {
                        int i=ClientVisibleDesertPyramidRaster.index(x,y,z,footprint,Y,Y+31);
                        if(fake[i]==ClientVisibleDesertPyramidRaster.ORANGE_TERRACOTTA
                                || fake[i]==ClientVisibleDesertPyramidRaster.BLUE_TERRACOTTA) {
                            fake[i]=ClientVisibleDesertPyramidRaster.OTHER;
                        }
                    }
                }
            }
            check(!new ClientVisibleDesertPyramidRaster(
                    scope,footprint,Y,Y+31,fake).audit().completeVisiblePerimeter(),
                    "普通砂岩围墙没有陶瓦纹饰不能归类沙漠神殿完整轮廓");
            check(ClientVisibleDesertPyramidRaster.classify("minecraft:diamond_ore")
                            == ClientVisibleDesertPyramidRaster.OTHER,
                    "矿物及假矿不应当做沙漠神殿图案");
            expectReject(() -> new ClientVisibleDesertPyramidRaster.Scope(
                    WORLD,"26.1.2",DIM),"已停用版本取证不准跨版复用");
            expectReject(() -> new ClientVisibleDesertPyramidRaster.Scope(
                    WORLD,"1.21.11",DIM),"旧版本取证不准跨版复用");
            System.out.println("P3.5 offline raster provenance and perimeter PASS "+version);
        }
        System.out.println("注意 上述是合成 BlockState 夹具 必须单独执行真实 runClient 联机验收");
    }

    private static byte[] synthetic(
            StructureFootprintInverter.BlockBounds bounds,int minY,int maxY) {
        return synthetic(bounds,bounds,minY,maxY);
    }

    private static byte[] synthetic(
            StructureFootprintInverter.BlockBounds bounds,
            StructureFootprintInverter.BlockBounds actual,int minY,int maxY) {
        int width=bounds.maxX()-bounds.minX()+3;
        int depth=bounds.maxZ()-bounds.minZ()+3;
        byte[] b=new byte[width*depth*(maxY-minY+1)];
        for(int x=actual.minX();x<=actual.maxX();x++) {
            for(int z=actual.minZ();z<=actual.maxZ();z++) {
                if(x==actual.minX() || x==actual.maxX()
                        || z==actual.minZ() || z==actual.maxZ()) {
                    b[ClientVisibleDesertPyramidRaster.index(x,Y,z,bounds,minY,maxY)]
                            =ClientVisibleDesertPyramidRaster.SANDSTONE;
                }
            }
        }
        for(int i=0;i<9;i++) {
            int x=actual.minX()+4+i, z=actual.minZ()+8;
            b[ClientVisibleDesertPyramidRaster.index(x,Y+1,z,bounds,minY,maxY)] =
                    i<4?ClientVisibleDesertPyramidRaster.ORANGE_TERRACOTTA:
                    i<5?ClientVisibleDesertPyramidRaster.BLUE_TERRACOTTA:
                    ClientVisibleDesertPyramidRaster.CARVED_OR_CUT;
        }
        return b;
    }

    private static void check(boolean ok,String why) {
        if(!ok) throw new AssertionError(why);
    }
    private static void expectReject(Runnable task,String why) {
        try {task.run();}
        catch(IllegalArgumentException expected){return;}
        throw new AssertionError(why);
    }
    private interface ReadTask{void run() throws IOException;}
    private static void expectIo(ReadTask task,String why) throws IOException {
        try{task.run();}
        catch(IOException expected){return;}
        throw new AssertionError(why);
    }
}
