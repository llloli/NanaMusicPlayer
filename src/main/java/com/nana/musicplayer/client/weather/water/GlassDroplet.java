package com.nana.musicplayer.client.weather.water;

/**
 * 玻璃表面的水滴状态。
 *
 * <p>除了位置/速度/尺寸/生命周期外，还维护等效体积质量、表面张力和局部湿润程度。
 * {@code mass} 使用与半径三次方一致的等效体积，融合时按体积相加。</p>
 */
final class GlassDroplet {
    float x;
    float y;
    float vx;
    float vy;
    float radius;
    float mass;
    /** 吸收静态装饰水珠后等待平滑并入的质量。 */
    float absorbedMass;
    float aspect;
    /** 轮廓谐波相位、轮廓扰动幅度和融合小凸起半径。 */
    float wobblePhase;
    float wobbleAmount;
    float lobeRadius;
    float age;
    float life;
    float pinRadius;
    float pinAge;
    float surfaceTension;
    float localWetness;
    boolean sliding;
    boolean merging;
    boolean alive = true;
}
