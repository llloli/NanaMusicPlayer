#version 150

uniform float Time;
uniform float Film;
uniform float Seed;
uniform vec4 ColorModulator;
uniform sampler2D Sampler0;
uniform float ClipEnabled;
uniform vec2 ClipCenter;
uniform vec2 ClipHalfSize;
uniform vec4 ClipRadii;

in vec2 clipPos;
in vec4 vertexColor;

out vec4 fragColor;

const float TAU = 6.28318530718;
// 坐标单位是“屏幕高度”，p.y 从上往下增大；这样重力方向就是 +p.y，且不同分辨率下比例一致。
const float STATIC_CELL_A = 0.055;
const float STATIC_CELL_B = 0.090;
const float STATIC_DENSITY_A = 0.13;
const float STATIC_DENSITY_B = 0.022;
const float DROP_CELL_W = 0.080;
const float DROP_CELL_H = 0.270;
const float DROP_DENSITY = 0.36;
const float STREAM_CELL_W = 0.160;
const float STREAM_DENSITY = 0.45;
const float STREAM_ORIGIN_Y = -0.12;
const float DROP_END_Y = 1.60;
const float TRAIL_MAX = 0.18;
const float EPSILON = 0.0012;
const float SLOPE_SCALE = 0.012;
const float REFRACTION = 0.014;

float hash21(vec2 p) {
    p = fract(p * vec2(123.34, 345.45));
    p += dot(p, p + 34.345);
    return fract(p.x * p.y);
}

vec2 hash22(vec2 p) {
    float n = hash21(p);
    return vec2(n, hash21(p + vec2(37.13, 17.71)));
}

float roundedBoxSdf(vec2 p, vec2 b, vec4 r) {
    r.xy = (p.x > 0.0) ? r.xy : r.zw;
    r.x = (p.y > 0.0) ? r.x : r.y;
    vec2 q = abs(p) - b + r.x;
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r.x;
}

// 采样主画面；lod 为 Mipmap 层级，拖尾用它直接得到低成本背景模糊。
vec3 frameSample(vec2 uv, float lod) {
    return textureLod(Sampler0, clamp(uv, vec2(0.0), vec2(1.0)), lod).rgb;
}

// 静态水珠层：每格最多一颗水珠。水珠受重力影响上窄下宽，横向比例和轮廓带随机扰动；
// 部分较大的水珠还会带一个融合的小凸起，接近水滴吞并/表面张力形成的不规则形状。
float staticField(vec2 p, float cell, float seed, float density, float lobeChance,
        float radiusMin, float radiusMax) {
    vec2 g = p / cell;
    vec2 id = floor(g);
    vec2 f = fract(g) - 0.5;

    float presence = hash21(id + seed);
    if (presence > density) {
        return 0.0;
    }

    vec2 center = (hash22(id + seed + vec2(11.3, 7.7)) - 0.5) * vec2(0.28, 0.20);
    float radius = mix(radiusMin, radiusMax, hash21(id + seed + vec2(5.1, 4.2)));
    float ratio = mix(0.78, 1.25, hash21(id + seed + vec2(9.3, 8.1)));
    float dy = f.y - center.y;
    float vertical = mix(0.75, 1.45, smoothstep(-radius, radius, dy));
    float width = radius * ratio
            * mix(0.78, 1.0, smoothstep(-radius, radius * 0.35, dy));

    vec2 q = vec2((f.x - center.x) / width, dy / (radius * vertical));
    float d = length(q);
    float angle = atan(q.y, q.x);
    float phase = hash21(id + seed + vec2(31.1, 17.3)) * TAU;
    d *= 1.0 + 0.085 * sin(angle * 3.0 + phase)
            + 0.040 * sin(angle * 5.0 - phase * 1.7);
    float h = pow(max(0.0, 1.0 - d * d), 0.62);

    if (lobeChance > 0.0
            && hash21(id + seed + vec2(21.7, 12.3)) < lobeChance) {
        vec2 lobeCenter = center + vec2(
                (hash21(id + seed + vec2(33.1, 6.9)) - 0.5) * radius * 0.9,
                radius * mix(0.35, 0.78, hash21(id + seed + vec2(7.3, 37.1))));
        float lobeRadius = radius
                * mix(0.34, 0.55, hash21(id + seed + vec2(2.9, 18.1)));
        float lobeRatio = mix(0.90, 1.18, hash21(id + seed + vec2(14.2, 3.7)));
        vec2 lobeQ = vec2((f.x - lobeCenter.x) / (lobeRadius * lobeRatio),
                (f.y - lobeCenter.y) / (lobeRadius * 1.12));
        float lobeD = length(lobeQ);
        float lobeAngle = atan(lobeQ.y, lobeQ.x);
        lobeD *= 1.0 + 0.05 * sin(lobeAngle * 3.0 + phase * 1.6);
        float lobeH = pow(max(0.0, 1.0 - lobeD * lobeD), 0.62);
        h = max(h, lobeH * 0.94);
    }

    return h * mix(0.75, 1.0, hash21(id + seed + vec2(41.2, 23.9)));
}

// 单颗动态水珠的横向轨迹：随机倾斜 + 两段不同频率的摆动。
// 头部沿这条轨迹滑落，拖尾则在同样的轨迹上按头部当前位置生成，因此不会是一排
// 完全相同的竖直线。
float waterPathX(float y, float trailStartY, float baseX, float lean,
        float waveAmp1, float waveFreq1, float wavePhase1,
        float waveAmp2, float waveFreq2, float wavePhase2) {
    float dy = y - trailStartY;
    return baseX + lean * dy
            + waveAmp1 * sin(dy * waveFreq1 + wavePhase1)
            + waveAmp2 * sin(dy * waveFreq2 + wavePhase2);
}

// 动态流痕层：四行网格槽位；每颗水珠在格子起点生成、粘滞积累后快速滑落，
// 滑落终点在屏幕下方，拖尾尾端随头部流出窗口后才复位。
vec2 dynamicField(vec2 p, float time, float seed) {
    float columnCoord = p.x / DROP_CELL_W;
    float column = floor(columnCoord);
    float localX = (columnCoord - column) * DROP_CELL_W;
    vec2 seedId = vec2(seed * 53.7, seed * 31.1);

    float height = 0.0;
    float trail = 0.0;
    // 四个纵向槽位对应屏幕网格的四行动态雨滴。
    for (int i = 0; i < 4; i++) {
        vec2 id = vec2(column, float(i)) + seedId;
        if (hash21(id + 31.7) > DROP_DENSITY) {
            continue;
        }

        float period = mix(4.0, 8.0, hash21(id + 2.3));
        float phase = hash21(id + 7.7);
        float cycle = fract(time / period + phase);
        float stick = mix(0.40, 0.68, hash21(id + 11.1));

        float restY = (float(i)
                + mix(0.10, 0.25, hash21(id + 21.3))) * DROP_CELL_H;
        float trailStartY = restY
                + mix(0.08, 0.13, hash21(id + 23.9)) * DROP_CELL_H;

        // 锯齿波：周期内头部缓慢粘滞爬行，随后快速滑落；grow 让水珠逐渐积累成形。
        float creep = min(cycle / max(stick, 1e-4), 1.0);
        float slip = smoothstep(stick, 1.0, cycle);
        float grow = smoothstep(0.0, stick, cycle);
        float headY = mix(restY, trailStartY, creep)
                + slip * (DROP_END_Y - trailStartY);

        float baseX = DROP_CELL_W * (0.5
                + (hash21(id + 5.5) - 0.5) * 0.26);
        float lean = (hash21(id + 8.3) - 0.5) * 0.10 * DROP_CELL_W;
        float waveAmp1 = mix(0.04, 0.10, hash21(id + 41.1)) * DROP_CELL_W;
        float waveFreq1 = mix(7.0, 16.0, hash21(id + 43.7));
        float wavePhase1 = hash21(id + 47.3) * TAU;
        float waveAmp2 = mix(0.010, 0.030, hash21(id + 53.1)) * DROP_CELL_W;
        float waveFreq2 = mix(14.0, 28.0, hash21(id + 59.7));
        float wavePhase2 = hash21(id + 61.1) * TAU;
        float headX = waterPathX(headY, trailStartY, baseX, lean,
                waveAmp1, waveFreq1, wavePhase1, waveAmp2, waveFreq2, wavePhase2);
        float headRadius = DROP_CELL_W * mix(0.07, 0.10, hash21(id + 9.1))
                * max(grow, 0.001);
        // 水珠受重力/速度拉伸：滑落时纵向拉长、横向收窄。
        float headRY = headRadius * mix(1.10, 1.32, hash21(id + 15.3))
                * mix(1.0, 1.55, slip);
        float headRX = headRadius * mix(1.0, 0.86, slip);

        float dy = p.y - headY;
        float taper = mix(0.84, 1.0, smoothstep(-headRY, 0.0, dy));
        float wobble = 0.14 * headRX * slip
                * sin(dy / max(headRY, 1e-4) * 3.2 + time * 7.0 + phase * TAU);
        vec2 q = vec2((localX - headX - wobble) / (headRX * taper),
                dy / max(headRY, 1e-4));
        float head = pow(max(0.0, 1.0 - dot(q, q)), 0.62);

        float dropTrail = 0.0;
        if (cycle > stick && headY > trailStartY) {
            float trailLimit = mix(0.11, TRAIL_MAX, hash21(id + 29.9));
            float trailLen = min(trailLimit, headY - trailStartY);
            if (trailLen > 1e-4) {
                float tailY = headY - trailLen;
                float u = clamp((p.y - tailY) / trailLen, 0.0, 1.0);
                float width = headRX * mix(0.34, 1.0, u);
                float centerTrail = waterPathX(p.y, trailStartY, baseX, lean,
                        waveAmp1, waveFreq1, wavePhase1,
                        waveAmp2, waveFreq2, wavePhase2);
                float x = (localX - centerTrail) / max(width, 1e-4);
                float section = max(0.0, 1.0 - x * x);
                float tailFade = smoothstep(0.0, 0.45, u);
                float belowHead = 1.0
                        - smoothstep(headY, headY + 0.03 * DROP_CELL_H, p.y);
                float slipFade = smoothstep(stick, stick + 0.05, cycle);
                dropTrail = section * 0.58 * tailFade * belowHead * slipFade;
            }
        }

        height = max(height, head);
        trail = max(trail, dropTrail);
    }

    return vec2(max(height, trail), trail);
}

// 长水流层：独立竖向网格，每条水流贯穿整个画面。
// 从窗外（屏幕上方）流入，沿玻璃蜿蜒后从下方流出，不在窗口中间凭空开始或结束。
// 沿程高度脉冲以 flowSpeed 向下移动，部分水流带珠状节。
vec2 streamField(vec2 p, float time, float seed) {
    float columnCoord = p.x / STREAM_CELL_W;
    float column = floor(columnCoord);
    float localX = (columnCoord - column) * STREAM_CELL_W;
    vec2 id = vec2(column, 11.3) + vec2(seed * 43.7, seed * 29.3);

    if (hash21(id + 3.7) > STREAM_DENSITY) {
        return vec2(0.0);
    }

    float baseX = STREAM_CELL_W * (0.5 + (hash21(id + 11.7) - 0.5) * 0.16);
    float lean = (hash21(id + 13.1) - 0.5) * 0.06 * STREAM_CELL_W;
    float waveAmp1 = mix(0.03, 0.08, hash21(id + 17.3)) * STREAM_CELL_W;
    float waveFreq1 = mix(5.0, 12.0, hash21(id + 19.1));
    float wavePhase1 = hash21(id + 23.7) * TAU;
    float waveAmp2 = mix(0.012, 0.028, hash21(id + 29.3)) * STREAM_CELL_W;
    float waveFreq2 = mix(11.0, 22.0, hash21(id + 31.9));
    float wavePhase2 = hash21(id + 37.7) * TAU;
    float centerX = waterPathX(p.y, STREAM_ORIGIN_Y, baseX, lean,
            waveAmp1, waveFreq1, wavePhase1, waveAmp2, waveFreq2, wavePhase2);

    float flowSpeed = mix(0.07, 0.20, hash21(id + 41.3));
    float pulseFreq = mix(15.0, 28.0, hash21(id + 43.1));
    float pulsePhase = (p.y - time * flowSpeed) * pulseFreq
            + hash21(id + 47.9) * TAU;
    float pulseShape = sin(pulsePhase);
    float beadAmount = mix(0.0, 0.45, hash21(id + 61.7));
    float beads = pow(max(pulseShape, 0.0), 6.0) * beadAmount;
    float pulse = mix(0.72, 1.0, hash21(id + 53.3))
            + mix(0.08, 0.22, hash21(id + 59.1)) * pulseShape + beads;

    float width = mix(0.0026, 0.0058, hash21(id + 67.3))
            * (0.78 + 0.22 * pulse);
    float x = (localX - centerX) / max(width, 1e-4);
    float section = max(0.0, 1.0 - x * x);
    float streamHeight = mix(0.26, 0.46, hash21(id + 71.1));
    float h = section * streamHeight * pulse;
    return vec2(h, h);
}

// 所有水痕层的高度场；随机种子改变每个格子的存在性、偏移和形状。
vec2 waterField(vec2 p, float time) {
    float h = staticField(p, STATIC_CELL_A, 3.1 + Seed * 61.7,
            STATIC_DENSITY_A, 0.15, 0.07, 0.14);
    h += staticField(p + vec2(0.17, 0.11), STATIC_CELL_B, 19.3 + Seed * 44.9,
            STATIC_DENSITY_B, 0.35, 0.06, 0.12);
    vec2 dynamic = dynamicField(p, time, Seed);
    vec2 stream = streamField(p, time, Seed);
    return vec2(min(h + dynamic.x + stream.x, 1.55),
            max(dynamic.y, stream.y));
}

void main() {
    vec2 frameSize = vec2(textureSize(Sampler0, 0));
    float aspect = frameSize.x / max(frameSize.y, 1.0);
    vec2 uv = gl_FragCoord.xy / frameSize;
    vec2 p = vec2(uv.x * aspect, 1.0 - uv.y);

    vec2 center = waterField(p, Time);
    vec2 right = waterField(p + vec2(EPSILON, 0.0), Time);
    vec2 down = waterField(p + vec2(0.0, EPSILON), Time);

    // 有限差分：采样相邻位置的高度差，得到高度场斜率。
    vec2 grad = clamp(vec2(right.x - center.x, down.x - center.x) / EPSILON,
            vec2(-360.0), vec2(360.0));

    float hRaw = center.x;
    float h = clamp(hRaw, 0.0, 1.0);
    float mask = smoothstep(0.010, 0.13, hRaw);
    if (mask <= 0.002) {
        discard;
    }

    // p.y 向下；屏幕坐标中的法线 y 分量朝上，所以这里翻转 y 的符号。
    vec3 normal = normalize(vec3(-grad.x * SLOPE_SCALE,
            grad.y * SLOPE_SCALE, 1.0));

    // 拖尾区域用更高的 Mipmap 层级采样，背景自然变模糊。
    float trailBlur = smoothstep(0.02, 0.32, center.y);
    float lod = trailBlur * 2.4;

    // 折射扭曲：沿法线偏移背景 UV，三通道略微错开形成轻微色散。
    vec2 shift = vec2(normal.x / aspect, normal.y) * REFRACTION;
    vec3 refracted;
    refracted.r = frameSample(uv + shift * 1.08, lod).r;
    refracted.g = frameSample(uv + shift, lod).g;
    refracted.b = frameSample(uv + shift * 0.92, lod).b;
    vec3 reflected = frameSample(uv - shift * 1.6, lod);
    float fresnel = pow(1.0 - h, 2.6);

    // 边缘光：高度较低、法线朝向光源的边缘更亮。
    float rimBand = smoothstep(0.0, 0.04, hRaw)
            * (1.0 - smoothstep(0.08, 0.35, hRaw));
    vec2 keyDir = normalize(vec2(-0.58, 0.80));
    float rimLight = rimBand
            * clamp(0.30 + 0.70 * max(dot(normal.xy, keyDir), 0.0), 0.0, 1.0);

    // 高光：多组光照方向叠加，水珠边缘和头部会出现细亮斑。
    vec3 lightKey = normalize(vec3(-0.55, 0.76, 0.30));
    vec3 lightBack = normalize(vec3(0.55, -0.30, 0.40));
    float spec = pow(max(dot(normal, lightKey), 0.0), 12.0) * 1.50;
    spec += pow(max(dot(normal, lightBack), 0.0), 24.0) * 0.50;
    float broad = pow(max(dot(normal, normalize(vec3(-0.45, 0.65, 0.20))), 0.0), 5.0);

    vec3 color = refracted;
    color = mix(color, color * vec3(0.88, 0.95, 1.02), 0.16 * mask);
    color = mix(color, reflected, 0.06 * fresnel * mask);

    // 轮廓暗边：只保留很薄的一圈，避免整颗水珠发黑；受光侧再由 rimLight/spec 提亮。
    float darkRim = rimBand
            * clamp(0.70 + 0.20 * (0.5 - 0.5 * dot(normal.xy, keyDir)), 0.0, 1.0);
    color *= 1.0 - 0.75 * darkRim;

    color = mix(color, vec3(1.0), clamp(spec + broad * 0.18, 0.0, 1.0));
    color += vec3(0.76, 0.90, 1.0) * rimLight * 0.75;
    color = clamp(color, vec3(0.0), vec3(1.0));

    float alpha = mask * clamp(0.12 + 0.30 * h + 0.48 * rimLight
            + 0.90 * spec + 0.18 * broad + 0.07 * trailBlur
            + 0.20 * rimBand + 0.12 * darkRim, 0.0, 1.0);
    alpha *= Film;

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
