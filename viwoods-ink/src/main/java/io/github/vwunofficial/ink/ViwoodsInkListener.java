package io.github.vwunofficial.ink;

public interface ViwoodsInkListener {
    ViwoodsInkListener NONE = new ViwoodsInkListener() {
    };

    default void onStrokeStart(ViwoodsInkEvent event) {
    }

    default void onStrokeEnd(ViwoodsInkEvent event) {
    }

    /** El lapiz esta cerca de la pantalla sin tocarla (HOVER_ENTER / HOVER_MOVE / HOVER_EXIT de Android). */
    default void onPenHover(int androidAction) {
    }

    default void onRenderResult(ViwoodsInkRenderResult result) {
    }

    default void onRenderFailure(ViwoodsInkRenderResult result) {
    }
}
