#version 150

uniform vec2 HalfSize;
// x = 右下，y = 右上，z = 左下，w = 左上。
uniform vec4 Radii;
uniform sampler2D Sampler0;

in vec2 localPos;
in vec2 screenUv;

out vec4 fragColor;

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
    // d > 0 在圆角形状外侧；外侧用快照（绘制子元素前的背景）覆盖，
    // 边界按像素覆盖率平滑过渡，和背景圆角的抗锯齿一致。
    float outside = clamp(0.5 + d / aa, 0.0, 1.0);
    if (outside <= 0.002) {
        discard;
    }
    vec4 snap = texture(Sampler0, screenUv);
    fragColor = vec4(snap.rgb, snap.a * outside);
}
