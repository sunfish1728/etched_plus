package com.chenjin.etchedplus.client;

import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.client.event.ModelEvent;
import net.minecraftforge.client.model.BakedModelWrapper;
import net.minecraftforge.client.model.data.ModelData;
import net.minecraftforge.client.model.data.ModelProperty;
import java.util.List;

final class EtchingTableModel extends BakedModelWrapper<BakedModel> {
    private static final ModelProperty<Boolean> ACTIVE=new ModelProperty<>();
    private final StylusPlane plane;

    private EtchingTableModel(BakedModel model,int turns) {
        super(model);
        plane=new StylusPlane(turns);
    }

    static void wrap(ModelEvent.ModifyBakingResult event) {
        String[] facings={"north","east","south","west"};
        for (int i=0;i<facings.length;i++) {
            var key=new ModelResourceLocation("etched","etching_table","facing="+facings[i]);
            int turns=i;
            event.getModels().computeIfPresent(key,(id,model)->new EtchingTableModel(model,turns));
        }
    }

    @Override public ModelData getModelData(BlockAndTintGetter level,BlockPos pos,BlockState state,ModelData data) {
        var base=super.getModelData(level,pos,state,data);
        return EtchClient.active(pos)?base.derive().with(ACTIVE,true).build():base;
    }

    @Override public List<BakedQuad> getQuads(BlockState state,Direction side,RandomSource random,
                                              ModelData data,RenderType layer) {
        var quads=super.getQuads(state,side,random,data,layer);
        if (!Boolean.TRUE.equals(data.get(ACTIVE))) return quads;
        return quads.stream().filter(q->!plane.matches(q.getVertices())).toList();
    }
}
