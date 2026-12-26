#version 150

// 水珠外形和边框仍来自自研参数；画面上的颜色、暗部和高光不再用固定色块，
// 而是折射/反射当前界面抓帧，再用菲涅耳和光照方向叠加高光。
uniform vec4 ShapeA; // top exponent, bottom exponent, top factor, center amplitude 1
uniform vec4 ShapeB; // center amplitude 2, irregular phase 1, irregular phase 2, center phase 1
uniform vec4 ShapeC; // center phase 2, shape wave amplitude, shape wave phase, lean
uniform vec4 ColorModulator;
uniform sampler2D Sampler0;
uniform float ClipEnabled;
uniform vec2 ClipCenter;
uniform vec2 ClipHalfSize;
uniform vec4 ClipRadii;

in vec2 localPos;
in vec2 clipPos;
in vec4 vertexColor;

out vec4 fragColor;

const float PI = 3.14159265359;
const float X_MARGIN = 1.4;

// 与 Java 端 shapeHalfWidth / shapeCenter 相同的轮廓函数。
// outHalf 是归一化到水珠宽度一半之前的外形半宽；outCenter 是归一化中心偏移。
void shapeAt(float u, out float outHalf, out float outCenter) {
    float sine = max(sin(PI * u), 0.0);
    float exponent = mix(ShapeA.x, ShapeA.y, u);
    float factor = mix(ShapeA.z, 1.0, u);
    float noise = 1.0
            + 0.08 * sin(u * 5.7 + ShapeB.y)
            + 0.04 * sin(u * 9.3 + ShapeB.z);
    outHalf = pow(sine, exponent) * factor * noise;
    outHalf *= 1.0 + ShapeC.y * sin(u * 6.2831853 * 1.6 + ShapeC.z);
    outHalf = max(outHalf, 0.0);
    outCenter = 2.0 * (
            ShapeA.w * sin(u * 3.4 + ShapeB.w)
                    + ShapeB.x * sin(u * 6.8 + ShapeC.x)
                    + ShapeC.w * (1.0 - u));
}

float roundedBoxSdf(vec2 p, vec2 b, vec4 r) {
    r.xy = (p.x > 0.0) ? r.xy : r.zw;
    r.x = (p.y > 0.0) ? r.x : r.y;
    vec2 q = abs(p) - b + r.x;
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r.x;
}

vec3 frameSample(vec2 uv) {
    return texture(Sampler0, clamp(uv, vec2(0.0), vec2(1.0))).rgb;
}

void main() {
    float u = clamp(localPos.y * 0.5 + 0.5, 0.0, 1.0);
    float halfWidth;
    float center;
    shapeAt(u, halfWidth, center);

    // 包围盒左右各留出余量，方便水珠左右摆动、偏移和被拉伸时不被矩形边界截断。
    vec2 p = vec2(localPos.x * X_MARGIN, localPos.y);
    float field = abs(p.x - center) - halfWidth;
    float aa = max(fwidth(field), 1e-4);
    float inside = clamp(0.5 - field / aa, 0.0, 1.0);
    if (inside <= 0.002) {
        discard;
    }

    // 轮廓梯度近似水滴表面法线，用于折射偏移、边缘暗部和多个高光。
    vec2 normal = normalize(vec2(dFdx(field), dFdy(field)) + vec2(1e-6));
    float thickness = clamp(-field / max(halfWidth, 0.12), 0.0, 1.0);
    float fresnel = pow(1.0 - thickness, 2.2);

    vec2 frameSize = vec2(textureSize(Sampler0, 0));
    vec2 screenUv = gl_FragCoord.xy / frameSize;
    // bodyPixels 是水珠归一化宽度的像素尺寸；折射偏移按水珠本身大小缩放。
    vec2 bodyPixels = 1.0 / max(fwidth(p), vec2(1e-5));
    float dropPixels = min(bodyPixels.x, bodyPixels.y);
    vec2 shift = normal * (dropPixels * (0.045 + 0.16 * thickness)) / frameSize;

    // 三个通道用略微不同的折射距离，产生很轻的色散。
    vec3 refracted;
    refracted.r = frameSample(screenUv + shift * 1.20).r;
    refracted.g = frameSample(screenUv + shift).g;
    refracted.b = frameSample(screenUv + shift * 0.82).b;

    // 反射同样从当前画面取色，再按菲涅耳的边缘反射权重混入；略微提亮反射色，
    // 并额外保留一个宽而钝的主光高光，让水珠在浅色背景上也能看出明显反光。
    vec3 reflected = min(frameSample(screenUv - shift * 1.55).rgb * 1.10 + 0.015, vec3(1.0));

    // 多个光照方向分别形成主高光、对侧弱高光和侧边窄高光。
    vec2 lightKey = normalize(vec2(-0.60, -0.80));
    vec2 lightBack = normalize(vec2(0.60, 0.80));
    vec2 lightSideA = normalize(vec2(0.60, -0.80));
    vec2 lightSideB = normalize(vec2(-0.60, 0.80));
    float glints = clamp(
            pow(max(dot(normal, lightKey), 0.0), 3.2) * 1.15
                    + pow(max(dot(normal, lightBack), 0.0), 3.2) * 0.80
                    + pow(max(dot(normal, lightSideA), 0.0), 6.0) * 0.50
                    + pow(max(dot(normal, lightSideB), 0.0), 6.0) * 0.35,
            0.0, 1.0);
    float broadSpec = pow(max(dot(normal, lightKey), 0.0), 2.2);

    vec3 color = mix(refracted, reflected, 0.32 * fresnel);
    color = mix(color, vec3(0.80, 0.93, 1.0), 0.055);
    color = mix(color, vec3(1.0),
            clamp(glints * 0.88 + broadSpec * 0.28 + fresnel * 0.18, 0.0, 1.0));

    float alpha = inside
            * clamp(0.27 + 0.46 * fresnel + 0.52 * glints + 0.18 * broadSpec, 0.0, 1.0);

    if (ClipEnabled > 0.5) {
        float clipD = roundedBoxSdf(clipPos - ClipCenter, ClipHalfSize, ClipRadii);
        float clipAA = max(fwidth(clipD), 1e-4);
        alpha *= clamp(0.5 - clipD / clipAA, 0.0, 1.0);
    }

    vec4 result = vec4(color, alpha) * vertexColor * ColorModulator;
    if (result.a <= 0.002) {
        discard;
    }
    fragColor = result;
}
