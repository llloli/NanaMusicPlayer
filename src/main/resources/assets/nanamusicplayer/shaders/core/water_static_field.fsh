#version 150

uniform sampler2D Sampler0;
uniform int Count;
uniform float Aspect;
uniform vec2 Resolution;

out vec4 fragColor;

const int MAX_DROPS = 2048;
// 装饰水珠明显比运动水珠扁，只用来提供细密、薄薄的凝结氛围。
const float HEIGHT_SCALE = 0.32;
const float SOFT_UNION = 0.16;

float smin(float a, float b, float k) {
    float h = clamp(0.5 + 0.5 * (b - a) / k, 0.0, 1.0);
    return mix(b, a, h) - k * h * (1.0 - h);
}

float heightProfile(float d) {
    float r = clamp(1.0 + d, 0.0, 1.0);
    return sqrt(max(0.0, 1.0 - r * r));
}

void main() {
    vec2 uv = gl_FragCoord.xy / max(Resolution, vec2(1.0));
    vec2 p = vec2(uv.x * Aspect, 1.0 - uv.y);

    float d = 1.0e4;
    float maxRadius = 0.0;
    for (int i = 0; i < MAX_DROPS; i++) {
        if (i >= Count) {
            break;
        }
        // 每个装饰水珠只需要一行 (x, y, radius, aspect)。
        vec4 a = texelFetch(Sampler0, ivec2(i, 0), 0);
        float radius = a.z;
        if (radius <= 1.0e-5) {
            continue;
        }
        // 静态装饰珠很小，2R 包围圆已覆盖扁率/梨形；绝大多数粒子在远处直接跳过。
        vec2 delta = p - a.xy;
        float reach = radius * 2.0;
        if (dot(delta, delta) > reach * reach) {
            continue;
        }
        vec2 lp = delta / radius;
        float aspect = max(a.w, 0.70);
        float pear = 1.0 + 0.08 * clamp(lp.y, -1.0, 1.0);
        vec2 q = vec2(lp.x / pear, lp.y / aspect);

        // 以位置哈希固定每个装饰珠的轻微不规则性，形状不随时间变化。
        float phase = fract(a.x * 37.7 + a.y * 61.3) * 6.2831853;
        float qlen = length(q);
        float angle = atan(q.y, q.x);
        qlen *= 1.0 + 0.035 * (sin(3.0 * angle + phase)
                + 0.5 * sin(5.0 * angle - phase * 1.7));
        float sd = qlen - 1.0;

        d = smin(d, sd, SOFT_UNION);
        if (sd < 0.5) {
            maxRadius = max(maxRadius, radius);
        }
    }

    float aa = max(fwidth(d) * 1.25, 1.0e-4);
    float mask = smoothstep(0.0, aa, -d);
    float height = maxRadius * HEIGHT_SCALE * heightProfile(d);
    fragColor = vec4(height, mask, maxRadius, 0.0);
}
