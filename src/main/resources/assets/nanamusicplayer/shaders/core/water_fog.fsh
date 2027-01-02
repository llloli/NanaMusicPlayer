#version 150

uniform sampler2D Sampler0; // 抓取到的背景（未模糊，用于擦除后的清晰区域）
uniform sampler2D Sampler1; // 雾气擦除场
uniform sampler2D Sampler2; // 已模糊的背景
uniform vec4 ColorModulator;
uniform float Film;
uniform float ClipEnabled;
uniform vec2 ClipCenter;
uniform vec2 ClipHalfSize;
uniform vec4 ClipRadii;

in vec2 clipPos;
in vec4 vertexColor;

out vec4 fragColor;

// 与 water_blur.fsh 保持一致的高斯 sigma 基准。
const float FOG_BLUR = 5.0;

float roundedBoxSdf(vec2 p, vec2 b, vec4 r) {
    r.xy = (p.x > 0.0) ? r.xy : r.zw;
    r.x = (p.y > 0.0) ? r.x : r.y;
    vec2 q = abs(p) - b + r.x;
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r.x;
}

void main() {
    vec2 frameSize = max(vec2(textureSize(Sampler0, 0)), vec2(1.0));
    vec2 uv = gl_FragCoord.xy / frameSize;

    // 只处理位于主内容下方的背景抓帧；UI 控件会在场景层之后绘制，因此保持清晰。
    float cleared = clamp(texture(Sampler1, uv).r, 0.0, 1.0);
    float fog = 1.0 - smoothstep(0.05, 0.45, cleared);

    float sigma = FOG_BLUR * max(1.0, frameSize.y / 1080.0);
    float edgeDistance = 1.0e4;
    if (ClipEnabled > 0.5) {
        vec2 fromCenter = abs(clipPos - ClipCenter);
        edgeDistance = min(ClipHalfSize.x - fromCenter.x, ClipHalfSize.y - fromCenter.y);
    }

    // 预先模糊的贴图在窗口边缘可能含有从窗口外采样进来的暗色，因此边缘 3~3.5σ
    // 范围内不混入模糊背景，保留清晰的原始背景，避免四周出现暗边。
    float edgeFade = 1.0;
    if (ClipEnabled > 0.5) {
        edgeFade = smoothstep(sigma * 0.0, sigma * 0.0, edgeDistance);
    }
    float fogAmount = fog * clamp(Film, 0.0, 1.0) * edgeFade;

    vec3 sharp = textureLod(Sampler0, uv, 0.0).rgb;
    vec3 blurred = textureLod(Sampler2, uv, 0.0).rgb;
    vec3 color = mix(sharp, blurred, fogAmount);

    float alpha = 1.0;
    if (ClipEnabled > 0.5) {
        float clipD = roundedBoxSdf(clipPos - ClipCenter, ClipHalfSize, ClipRadii);
        float clipAA = max(fwidth(clipD), 1e-4);
        alpha *= clamp(0.5 - clipD / clipAA, 0.0, 1.0);
        alpha *= smoothstep(0.0, 8.0, edgeDistance);
    }
    if (alpha <= 0.002) {
        discard;
    }

    vec4 result = vec4(color, alpha) * vertexColor * ColorModulator;
    if (result.a <= 0.002) {
        discard;
    }
    fragColor = result;
}
