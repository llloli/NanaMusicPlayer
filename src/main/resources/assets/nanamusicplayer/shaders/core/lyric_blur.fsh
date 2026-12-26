#version 150

uniform sampler2D Sampler0;
uniform vec2 BlurDir;
uniform float BlurScale;

in vec2 texCoord0;

out vec4 fragColor;

void main() {
    vec2 texel = 1.0 / vec2(textureSize(Sampler0, 0));
    vec2 step = texel * BlurDir * BlurScale;

    vec4 sum = texture(Sampler0, texCoord0) * 0.2270270270;
    sum += texture(Sampler0, texCoord0 + step * 1.3846153846) * 0.3162162162;
    sum += texture(Sampler0, texCoord0 - step * 1.3846153846) * 0.3162162162;
    sum += texture(Sampler0, texCoord0 + step * 3.2307692308) * 0.0702702703;
    sum += texture(Sampler0, texCoord0 - step * 3.2307692308) * 0.0702702703;

    fragColor = sum;
}
