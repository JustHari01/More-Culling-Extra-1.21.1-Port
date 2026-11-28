package ca.fxco.morecullingextra.mixin;

import ca.fxco.morecullingextra.api.ExtendedBakedModel;
import ca.fxco.morecullingextra.api.ExtendedBlockModel;
import ca.fxco.morecullingextra.cullcondition.CullCondition;
import net.minecraft.client.renderer.block.model.BlockModel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.Material;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelBaker;
import net.minecraft.client.resources.model.ModelState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.Function;

@Mixin(BlockModel.class)
public class BlockModel_Mixin implements ExtendedBlockModel {

    private CullCondition condition = null;

    @Override
    public void setCullCondition(CullCondition condition) {
        this.condition = condition;
    }

    @Override
    public CullCondition getCullCondition() {
        return condition;
    }

    @Inject(
            method = "bake(Lnet/minecraft/client/resources/model/ModelBaker;Lnet/minecraft/client/renderer/block/model/BlockModel;Ljava/util/function/Function;Lnet/minecraft/client/resources/model/ModelState;Z)Lnet/minecraft/client/resources/model/BakedModel;",
            at = @At(value = "TAIL")
    )
    private void passCondition(ModelBaker baker, BlockModel model,
                               Function<Material, TextureAtlasSprite> spriteGetter, ModelState state,
                               boolean guiLight3d, CallbackInfoReturnable<BakedModel> cir) {
        ((ExtendedBakedModel) cir.getReturnValue()).setCullCondition(condition);
    }
}
