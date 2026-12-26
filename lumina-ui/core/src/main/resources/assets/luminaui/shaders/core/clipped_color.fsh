#version 150

in vec4 vertexColor;
in vec2 clipPos;

uniform vec4 ColorModulator;
uniform float ClipEnabled;
uniform vec2 ClipCenter;
uniform vec2 ClipHalfSize;
uniform vec4 ClipRadii;

out vec4 fragColor;

float roundedBoxSdf(vec2 p, vec2 b, vec4 r) {
    r.xy = (p.x > 0.0) ? r.xy : r.zw;
    r.x = (p.y > 0.0) ? r.x : r.y;
    vec2 q = abs(p) - b + r.x;
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r.x;
}

void main() {
    vec4 color = vertexColor;
    if (color.a == 0.0) {
        discard;
    }
    if (ClipEnabled > 0.5) {
        float d = roundedBoxSdf(clipPos - ClipCenter, ClipHalfSize, ClipRadii);
        float aa = max(fwidth(d), 1e-4);
        color.a *= clamp(0.5 - d / aa, 0.0, 1.0);
        if (color.a <= 0.002) {
            discard;
        }
    }
    fragColor = color * ColorModulator;
}
