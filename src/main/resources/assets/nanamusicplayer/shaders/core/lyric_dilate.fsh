#version 150

uniform sampler2D Sampler0;
uniform float Radius;
uniform vec2 TexelSize;

in vec2 texCoord0;

out vec4 fragColor;

void main() {
    float alpha = texture(Sampler0, texCoord0).a;
    // 更宽的描边需要更多角度采样，否则采样偏移的并集会在边缘形成明显方块；
    // 较小描边保持低采样以节省开销。
    int directionCount = Radius >= 24.0 ? 64 : Radius >= 12.0 ? 48 : Radius >= 6.0 ? 32 : 16;
    for (int i = 0; i < directionCount; i++) {
        float angle = 6.28318530718 * float(i) / float(directionCount);
        vec2 dir = vec2(cos(angle), sin(angle)) * TexelSize * Radius;
        alpha = max(alpha, texture(Sampler0, texCoord0 + dir * 0.5).a);
        alpha = max(alpha, texture(Sampler0, texCoord0 + dir).a);
    }
    fragColor = vec4(alpha);
}
