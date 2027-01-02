package com.nana.musicplayer.client.weather.water;

/**
 * 镜头表面的水滴状态。
 *
 * <p>镜头水滴只维护位置、速度、尺寸、生命周期和表面张力等简化参数；它不参与玻璃
 * 水滴的融合与湿润痕迹模拟，因此镜头和玻璃两套系统互不影响。</p>
 */
final class LensDroplet {
    float x;
    float y;
    float vx;
    float vy;
    float radius;
    /** 等效体积质量，与半径三次方一致。 */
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
    boolean sliding;
    boolean merging;
    boolean alive = true;
}
