package com.nana.musicplayer.client.weather.water;

/**
 * 玻璃上的静态装饰水珠。
 *
 * <p>只负责营造细密、扁薄的凝结氛围：不参与下落、生长、生命周期和彼此融合，
 * 只有被滑动的镜头/玻璃水滴撞到时才被吸收。质量按半径三次方保存，吸收时并入
 * 运动水滴。</p>
 */
final class StaticBead {
    float x;
    float y;
    float radius;
    float mass;
    float aspect;
    boolean alive = true;
}
