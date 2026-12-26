#version 150

uniform vec2 HalfSize;
// x = 右下，y = 右上，z = 左下，w = 左上。
uniform vec4 Radii;
uniform vec4 ColorModulator;
uniform sampler2D Sampler0;

in vec2 localPos;
in vec2 clipPos;
in vec2 texUv;
in vec4 vertexColor;

out vec4 fragColor;

// 画布坐标下的 SDF 圆角遮罩；ClipEnabled 为 0 时完全不参与计算。
uniform float ClipEnabled;
uniform vec2 ClipCenter;
uniform vec2 ClipHalfSize;
uniform vec4 ClipRadii;

// 与 rounded_rect.fsh 相同的圆角矩形 SDF。
float roundedBoxSdf(vec2 p, vec2 b, vec4 r) {
    r.xy = (p.x > 0.0) ? r.xy : r.zw;
    r.x = (p.y > 0.0) ? r.x : r.y;
    vec2 q = abs(p) - b + r.x;
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r.x;
}

void main() {
    float d = roundedBoxSdf(localPos, HalfSize, Radii);
    float aa = max(fwidth(d), 1e-4);
    // d < 0 在圆角矩形内；边界在一个物理像素内平滑过渡。
    float inside = clamp(0.5 - d / aa, 0.0, 1.0);
    if (inside <= 0.002) {
        discard;
    }
    vec4 color = texture(Sampler0, texUv) * vertexColor * ColorModulator;
    float alpha = color.a * inside;
    if (ClipEnabled > 0.5) {
        float clipD = roundedBoxSdf(clipPos - ClipCenter, ClipHalfSize, ClipRadii);
        float clipAA = max(fwidth(clipD), 1e-4);
        alpha *= clamp(0.5 - clipD / clipAA, 0.0, 1.0);
    }
    if (alpha <= 0.002) {
        discard;
    }
    fragColor = vec4(color.rgb, alpha);
}
