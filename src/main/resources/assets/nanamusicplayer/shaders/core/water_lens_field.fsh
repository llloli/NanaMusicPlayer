#version 150

uniform sampler2D Sampler0;
uniform int Count;
uniform float Aspect;
uniform float Time;
uniform vec2 Resolution;

out vec4 fragColor;

const int MAX_DROPS = 192;
// 球冠顶点高度与底面半径的比例，对应接触角约 55 度。
const float HEIGHT_SCALE = 0.52;
const float SOFT_UNION = 0.16;

float smin(float a, float b, float k) {
    float h = clamp(0.5 + 0.5 * (b - a) / k, 0.0, 1.0);
    return mix(b, a, h) - k * h * (1.0 - h);
}

// 归一化 SDF 到球冠高度：中心最高，边缘降到 0。
float heightProfile(float d) {
    float r = clamp(1.0 + d, 0.0, 1.0);
    return sqrt(max(0.0, 1.0 - r * r));
}

void main() {
    vec2 uv = gl_FragCoord.xy / max(Resolution, vec2(1.0));
    // 模拟坐标 p.y 向下；镜头水滴的 x 范围与 Aspect 一致。
    vec2 p = vec2(uv.x * Aspect, 1.0 - uv.y);

    float d = 1.0e4;
    float maxRadius = 0.0;
    for (int i = 0; i < MAX_DROPS; i++) {
        if (i >= Count) {
            break;
        }
        // 每个水滴占两个 RGBA32F 纹理元素：位置/尺寸、尾部/保留参数。
        vec4 a = texelFetch(Sampler0, ivec2(i, 0), 0);
        float radius = a.z;
        if (radius <= 1.0e-5) {
            continue;
        }
        // 先做廉价包围圆剔除：拉长身体和长尾最大约 3.1R，用 4.5R 留足余量。
        // 远处的粒子不再读取第二行，也不再做 SDF/谐波计算。
        vec2 delta = p - a.xy;
        float reach = radius * 4.5;
        if (dot(delta, delta) > reach * reach) {
            continue;
        }
        vec4 b = texelFetch(Sampler0, ivec2(i, 1), 0);
        vec2 lp = delta / radius;
        float slide = clamp(b.x, 0.0, 1.0);

        // 滑动时整体前倾拉长、下端收窄并左右摆动；静止时只保留缓慢的轮廓呼吸。
        float bodyAspect = max(a.w, 0.55) * (1.0 + 0.42 * slide);
        float pear = 1.0 + 0.20 * clamp(lp.y, -1.0, 1.0);
        float yn = clamp(lp.y / bodyAspect, -1.0, 1.0);
        float taper = 1.0 - 0.32 * slide * smoothstep(0.0, 1.0, yn);
        float animPhase = b.y + Time * (0.18 + 2.0 * slide);
        float sway = 0.0;
        if (slide > 0.01) {
            sway = 0.11 * slide * sin(animPhase + 1.9 * yn)
                    * smoothstep(-0.2, 1.0, yn);
        }
        vec2 q = vec2((lp.x - sway) / (pear * taper), lp.y / bodyAspect);
        float qlen = length(q);
        float wobble = clamp(b.z, 0.0, 0.30) * (1.0 + 0.35 * slide);
        if (wobble > 0.001) {
            float angle = atan(q.y, q.x);
            qlen *= 1.0 + wobble * (0.62 * sin(3.0 * angle + animPhase)
                    + 0.38 * sin(5.0 * angle - animPhase * 1.7));
        }
        float sd = qlen - 1.0;

        // 部分水珠额外融合一个小凸起，形成不规则轮廓；凸起方向保持稳定。
        float lobe = clamp(b.w, 0.0, 0.55);
        if (lobe > 0.001) {
            float lobeAngle = b.y * 1.7;
            vec2 lobeCenter = vec2(cos(lobeAngle), sin(lobeAngle)) * 0.72;
            sd = smin(sd, length(lp - lobeCenter) / lobe - 1.0, SOFT_UNION);
        }

        // 滑动时的长尾：主体下方接椭圆尾和末端小珠，尾长随速度变化并左右摆动。
        if (slide > 0.01) {
            float tailSway = 0.10 * slide * sin(animPhase * 1.2);
            float tailCenterY = bodyAspect + 0.04 + 0.22 * slide;
            vec2 tailQ = vec2((lp.x - tailSway) / (0.28 - 0.08 * slide),
                    (lp.y - tailCenterY) / (0.28 + 0.40 * slide));
            sd = smin(sd, length(tailQ) - 1.0, SOFT_UNION);
            vec2 tipCenter = vec2(tailSway * 1.2,
                    tailCenterY + 0.30 + 0.45 * slide);
            float tipRadius = 0.05 + 0.06 * slide;
            sd = smin(sd, length((lp - tipCenter) / tipRadius) - 1.0, SOFT_UNION);
        }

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
