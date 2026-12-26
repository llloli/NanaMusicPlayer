#version 150

uniform vec2 ViewSize;
// 与 rounded_rect.fsh 一致：x = 右下，y = 右上，z = 左下，w = 左上。
uniform vec4 Radii;
uniform vec2 HalfSize;
uniform float EdgeWidth;
uniform vec4 ColorModulator;
uniform sampler2D Sampler0;

in vec2 localPos;
in vec2 canvasPos;
in vec4 vertexColor;

out vec4 fragColor;

// 四个虚拟高光方向：主反射、内部反射（对侧）和两侧较弱的次级反射。
// 真实玻璃的多个高光来自前后表面反射和内部多次反射（全反射）；这里用多组高光方向近似，
// 它们与边缘法线的点积决定每个高光弧出现的位置。改光照方向时保持每个向量长度为 1。
const vec2 GLINT_KEY = vec2(-0.6, -0.8);
const vec2 GLINT_BACK = vec2(0.6, 0.8);
const vec2 GLINT_SIDE_A = vec2(0.6, -0.8);
const vec2 GLINT_SIDE_B = vec2(-0.6, 0.8);

// 四组高光的整体旋转角：屏幕内顺时针为正，单位度。0=保持当前方向；
// 36.87 约等于把左上主光转到正上方，负值逆时针。
const float LIGHT_ANGLE = 90;

// 色散：R/B 通道相对 G 通道多/少采样的距离（相对边缘宽度）。数值越大，棱镜彩边越明显。
const float CHROMA_SCALE = 1.6;
const float CHROMA_MIN = 0.5;

// 折射背景颜色的饱和度。模糊后的背景容易发灰，>1 可以把颜色拉回来。
const float REFRACTION_SATURATION = 1.55;

// 高光白化：base + glints * gain。降低 gain 会保留更多折射色，数值越高高光越白。
const float WHITE_MIX_BASE = 0.02;
const float WHITE_MIX_GLINT = 0.78;

vec2 rotateLight(vec2 v) {
    float a = radians(LIGHT_ANGLE);
    float c = cos(a);
    float s = sin(a);
    return vec2(c * v.x - s * v.y, s * v.x + c * v.y);
}

float roundedBoxSdf(vec2 p, vec2 b, vec4 r) {
    r.xy = (p.x > 0.0) ? r.xy : r.zw;
    r.x = (p.y > 0.0) ? r.x : r.y;
    vec2 q = abs(p) - b + r.x;
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r.x;
}

vec3 backdrop(vec2 p) {
    // 模糊帧纹理的原点在左下角，和 UI 的 y 向下坐标相反。
    vec2 uv = vec2(p.x / ViewSize.x, 1.0 - p.y / ViewSize.y);
    return texture(Sampler0, clamp(uv, vec2(0.0), vec2(1.0))).rgb;
}

// 单个高光方向：主光/内部反射用较宽的分布，侧面的次级反射用更窄的分布。
float glint(vec2 n, vec2 lightDir, float sharpness) {
    return pow(max(dot(n, lightDir), 0.0), sharpness);
}

void main() {
    float d = roundedBoxSdf(localPos, HalfSize, Radii);
    float aa = max(fwidth(d), 1e-4);
    float inside = clamp(0.5 - d / aa, 0.0, 1.0);
    float dist = -d;
    float band = 1.0 - smoothstep(0.0, max(EdgeWidth, 0.5), dist);
    if (inside <= 0.002 || band <= 0.002) {
        discard;
    }

    // SDF 的梯度指向形状外侧，直接作为边缘法线使用。
    vec2 n = normalize(vec2(dFdx(d), dFdy(d)) + vec2(1e-6));

    // 从边缘外侧附近的模糊背景取样。三个通道使用略微不同的距离，
    // 产生很轻的色散，让边框的明暗和颜色都随它所在的位置变化。
    float off = max(EdgeWidth * 2.5, 0.75);
    float disp = max(EdgeWidth * CHROMA_SCALE, CHROMA_MIN);
    vec3 refr;
    refr.r = backdrop(canvasPos + n * (off + disp)).r;
    refr.g = backdrop(canvasPos + n * off).g;
    refr.b = backdrop(canvasPos + n * (off - disp)).b;

    // 放大多通道之间的色差；如果背景是纯色，色差仍然来自上面的采样距离。
    float luma = dot(refr, vec3(0.2126, 0.7152, 0.0722));
    refr = clamp(mix(vec3(luma), refr, REFRACTION_SATURATION), 0.0, 1.0);

    // 多段高光叠加；不同权重决定一次能看到 2、3 还是 4 段（较弱的侧光可以按需调低）。
    float glints = clamp(
            glint(n, rotateLight(GLINT_KEY), 4.0) * 1.00
                    + glint(n, rotateLight(GLINT_BACK), 4.0) * 0.80
                    + glint(n, rotateLight(GLINT_SIDE_A), 7.0) * 0.55
                    + glint(n, rotateLight(GLINT_SIDE_B), 7.0) * 0.40,
            0.0, 1.0);

    // 不再用一个主光加一个反向阴影，而是让多段高光自然形成明暗变化；
    // 高光之间的区域保留背景折射色。
    vec3 color = mix(refr, vec3(1.0), WHITE_MIX_BASE + WHITE_MIX_GLINT * glints);

    vec4 tint = vertexColor * ColorModulator;
    if (tint.a <= 0.002) {
        discard;
    }
    float alpha = inside * band * (0.58 + 0.32 * glints);
    fragColor = vec4(clamp(color, 0.0, 1.0) * tint.rgb, alpha * tint.a);
}
