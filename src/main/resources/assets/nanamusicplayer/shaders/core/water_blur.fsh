#version 150

uniform sampler2D Sampler0;
uniform vec2 Direction;
uniform vec2 Resolution;
uniform float FrameHeight;
uniform float SampleScale;

out vec4 fragColor;

// 与 water_fog.fsh 保持一致的高斯 sigma 基准；分辨率换算和横向/纵向缩放由
// FrameHeight / SampleScale 传入。分离式高斯每轴 25 次采样，既避免稀疏大核重影，
// 又比每轴 33 次减少约四分之一的模糊采样量。
const float FOG_BLUR = 5.0;

void main() {
    vec2 uv = gl_FragCoord.xy / max(Resolution, vec2(1.0));
    vec2 sourceSize = max(vec2(textureSize(Sampler0, 0)), vec2(1.0));
    float sigma = FOG_BLUR * max(1.0, FrameHeight / 1080.0) * SampleScale;
    float stepPx = max(0.25, sigma * 3.0 / 12.0);

    vec3 sum = vec3(0.0);
    float weightSum = 0.0;
    for (int i = -12; i <= 12; i++) {
        float distance = i * stepPx;
        float weight = exp(-0.5 * distance * distance / max(1.0e-4, sigma * sigma));
        vec2 offset = Direction * distance / sourceSize;
        sum += textureLod(Sampler0, uv + offset, 0.0).rgb * weight;
        weightSum += weight;
    }
    fragColor = vec4(sum / max(1.0e-5, weightSum), 1.0);
}
