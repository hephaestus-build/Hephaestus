import { SAMPLES, TOP } from "./form";
import { PROFILE_ROWS } from "./movement";

export const VERTEX = `#version 300 es
in vec2 corner;
out vec2 screen;
void main() { screen = corner; gl_Position = vec4(corner, 0., 1.); }`;

/**
 * One ray per pixel walks to the surface that the profile describes. `detailed` adds what is only
 * visible in a large picture: the soft grooves, the strands inside the body, and the lit strand.
 */
export const fragment = (detailed: boolean) => `#version 300 es
precision highp float;
precision highp sampler2D;
in vec2 screen;
out vec4 result;
uniform sampler2D profile, light;
uniform vec4 frame;  // left, right, bottom, top of the picture in the world
uniform float pixel; // the width of one pixel in the world
uniform vec3 gaze;   // x, y, how far the eyes are open
uniform vec4 eye;    // half width, half height, half distance, height
uniform float time;
uniform int most;
const bool DETAILED = ${String(detailed)};
const int LIMBS = ${String(PROFILE_ROWS / 2)};
const float N = ${String(SAMPLES)}., TOP = ${String(TOP)};
const float HEAT = .21, YAW = -.037, JOIN = .22, GROOVES = 23.;
mat3 turn;
bool exact = false;

float sat(float v) { return clamp(v, 0., 1.); }

// A cubic spline over the height, in two reads. From close, the 256 steps that a graphics chip has
// between two samples show as fine lines, so the surface itself reads the samples one by one.
vec4 row(float y, float r) {
	float s = sat(y / TOP) * (N - 1.), i = floor(s), f = s - i;
	float a = (1. - f) * (1. - f) * (1. - f) / 6., b = (3. * f * f * f - 6. * f * f + 4.) / 6., d = f * f * f / 6.;
	if (exact) {
		int c = int(i), last = int(N) - 1, j = int(r);
		return a * texelFetch(profile, ivec2(max(c - 1, 0), j), 0) + b * texelFetch(profile, ivec2(c, j), 0)
			+ (1. - a - b - d) * texelFetch(profile, ivec2(min(c + 1, last), j), 0) + d * texelFetch(profile, ivec2(min(c + 2, last), j), 0);
	}
	float g = a + b, v = (r + .5) / ${String(PROFILE_ROWS)}.;
	return g * textureLod(profile, vec2((i - .5 + b / g) / N, v), 0.)
		+ (1. - g) * textureLod(profile, vec2((i + 1.5 + d / (1. - g)) / N, v), 0.);
}
float lean(vec3 p) { return p.y - p.x * .098 * (.5 - .5 * cos(3.14159 * sat(p.y / 1.94))); }
float limb(vec3 p, float y, int k, out vec4 s) {
	s = row(y, float(2 * k));
	float w = max(s.w, .3);
	return (length(vec2(p.x - s.x, (p.z - s.y) / w)) - s.z) * w;
}
float join(float a, float b) { float h = max(JOIN - abs(a - b), 0.) / JOIN; return min(a, b) - h * h * h * JOIN / 6.; }
float map(vec3 p) {
	float y = lean(p);
	vec4 s;
	return max(join(limb(p, y, 0, s), limb(p, y, 1, s)), -.02 - p.y);
}
// The height for the color, and the warmth, of the limb that is near.
vec2 tone(vec3 p) {
	float y = lean(p), sum = 0.;
	vec2 v = vec2(0.);
	vec4 s;
	for (int k = 0; k < LIMBS; k++) {
		float w = exp(-max(limb(p, y, k, s), 0.) * 16.);
		v += w * row(y, float(2 * k + 1)).xy;
		sum += w;
	}
	return v / max(sum, 1e-5);
}
float blob(vec2 u, vec2 c, vec2 s) { vec2 z = (u - c) / s; return exp(-dot(z, z)); }
float cup(float v) { return max(0., .5 + .5 * cos(v)); }
float twist(float h) { float m = clamp(h - 1.1, -1.2, 1.4); return 1.07 * (h - 1.1) + .127 * m * m * m; }

// The grooves: x is the depth of the cut, y the glow in it.
vec2 groove(vec3 p, vec4 s, float h) {
	vec2 d = vec2(p.x - s.x, -(p.z - s.y) / s.w);
	float u = atan(d.y, d.x) + 1.5708 - 1.228 - twist(h);
	float fade = (.08 + .92 * pow(cup(u - .438), 1.6)) * (.5 - .5 * cos(3.14159 * sat(h / .419)));
	vec2 f = vec2((p.x - .13) / .76, (h - 1.17) / .44);
	if (d.y < 0.) fade *= 1. - exp(-dot(f, f) * dot(f, f));
	vec2 n = normalize(vec2(d.x * s.w, d.y));
	float e = sat((abs(n.x * .259 - n.y * .966) - .10) / .62);
	fade *= e * e * (3. - 2. * e) * (1. - smoothstep(.75, 1.55, h));
	float wave = pow(cup(GROOVES * (u - time * .05)), 1.36);
	return vec2(.026 * fade * wave * s.z, fade * pow(wave, 2.5) * smoothstep(0., .06, .026));
}

// The body is a clear gas: fine strands run through it from the foot to the tip, on shells one inside the other.
// Whole numbers, because each graphics chip rounds a hash of a sine differently and would draw other strands.
float rnd(float n) {
	uint s = uint(n + .5) * 747796405u + 202u, w = ((s >> ((s >> 28u) + 4u)) ^ s) * 277803737u;
	return float(((w >> 22u) ^ w) >> 8u) / 16777216.;
}
float strands(float u, float h, float r, float many, float seed, float wide) {
	u += .07 * sin(h * 1.7 + seed * 2.1 + time * .5);
	float c = many * u / 6.28318, id = floor(c), sum = 0.;
	for (int i = -1; i < 2; i++) {
		float k = mod(id + float(i), many) + seed * 61.;
		float mid = id + float(i) + .5 + .55 * (rnd(k) - .5) + .07 * sin(h * (1.1 + rnd(k + 3.)) + k);
		float w = wide * mix(.6, 1.5, rnd(k + 7.)), d = abs(c - mid) * 6.28318 / many * r, soft_ = max(w, pixel * 1.2);
		sum += exp(-d * d / (soft_ * soft_)) * (w / soft_) * (.25 + .75 * rnd(k + 5.) * rnd(k + 5.))
			* (.70 + .30 * sin(h * (1.3 + rnd(k)) + k * 3. + time * .8));
	}
	return sum;
}
vec3 inside(vec3 p, vec3 rd, vec3 n, vec3 color, int k) {
	float r_ = float(2 * k), bend = k > 0 ? .45 : 1.;
	vec3 many = k > 0 ? vec3(13., 15., 10.) : vec3(21., 25., 17.);
	vec3 r = refract(rd, n, .86);
	float h0 = lean(p);
	vec4 s = row(h0, r_);
	vec3 v0 = vec3((p.x - s.x) / s.z, (p.z - s.y) / (s.w * s.z), h0);
	float thin = smoothstep(.0, .30, s.z), g = max(1., length(v0.xy)), dl = 1.35 * max(s.z, .06) / 9.;
	float silk = 0., deep = 0., line = 0.;
	for (int i = 1; i <= 9; i++) {
		vec3 q = p + r * dl * float(i);
		float h = lean(q);
		s = row(h, r_);
		if (s.z < .004) break;
		vec3 v1 = vec3((q.x - s.x) / s.z, (q.z - s.y) / (s.w * s.z), h);
		vec2 e = v1.xy - v0.xy;
		float A = dot(e, e), B = dot(v0.xy, e), L = dot(v0.xy, v0.xy);
		for (int j = 0; j < 3; j++) { // Only the side that faces the viewer: strands behind it would cross.
			float R = j == 0 ? .95 : j == 1 ? .76 : .52;
			float D = B * B - A * (L - R * R * g * g), x = (-B - sqrt(max(D, 0.))) / A;
			if (D <= 0. || x < 0. || x >= 1.) continue;
			vec3 m = mix(v0, v1, x);
			float a = atan(-m.y, m.x) - twist(m.z) * bend, rr = R * g * s.z;
			float graze = smoothstep(.10, .95, sqrt(D) / (R * g) * s.z / dl) * (1. - smoothstep(5., 8.8, float(i) - 1. + x));
			float t = graze * strands(a, m.z, rr, many[j], float(j) + 1. + r_, j == 0 ? .012 : j == 1 ? .034 : .075);
			if (j > 0) { deep += t * .9; continue; }
			silk += t;
			if (k > 0) continue;
			// One strand of the body catches the light, from the foot to the tip.
			float u = a + twist(m.z) * .55 + .5, d = abs(atan(sin(u), cos(u))) * rr;
			float w = mix(.013, .006, sat(m.z / 2.6)), f = max(w, pixel * 1.2);
			line += graze * (exp(-d * d / (f * f)) * w / f + .20 * exp(-d * d / (w * w * 60.))) * (1. - smoothstep(2.7, 3.6, m.z));
		}
		v0 = v1;
	}
	vec3 c = color * mix(vec3(1.), vec3(.97, .89, .84) + vec3(.08, .27, .24) * sat(deep * 1.1), .7975) + vec3(1., .66, .28) * silk * .0715;
	c = mix(mix(color, c, thin), vec3(1., .93, .72), sat(line) * .9 * smoothstep(0., .05, sat(thin)));
	return min(c, vec3(1., .95, .76));
}

// The eyes: polished black stones in the surface.
vec3 eyes(vec3 p, vec3 color) {
	vec2 w = p.xy - vec2(.169 + gaze.x, eye.w + gaze.y);
	float side = sign(w.x);
	vec2 k = vec2(w.x - side * eye.z, w.y - side * .011) / vec2(eye.x, eye.y * gaze.z);
	float r = length(k), edge = max(.012, pixel / eye.x), near_ = DETAILED ? 1. : 0.;
	if (p.z <= .10 || r >= 1.9) return color;
	color *= 1. - vec3(.16, .22, .22) * exp(-pow(max(0., r - 1.) / .26, 2.)) * sat(.75 - .45 * k.y);
	vec3 metal = mix(vec3(.55, .25, .04), vec3(1., .72, .26), sat(.40 + .62 * k.y - .40 * k.x));
	float rim = 1.085 - .06 * near_, blur = edge + .05 * near_;
	color = mix(color, mix(metal, color * vec3(.80, .62, .52), near_), 1. - smoothstep(rim - blur, rim + blur, r));
	color += near_ * vec3(.10, .07, .03) * exp(-pow(max(0., r - 1.05) / .34, 2.)) * sat(.45 - .6 * k.y);
	vec3 stone = vec3(.030, .024, .052);
	stone += vec3(.34, .33, .40) * blob(k, vec2(-.36, .30), vec2(.24, .50)) * sat(1.3 - r)
		+ vec3(.10, .10, .15) * blob(k, vec2(.62, .12), vec2(.13, .52)) + vec3(.36, .13, .02) * blob(k, vec2(.05, -1.02), vec2(.70, .30));
	vec2 z = (k - vec2(-.30 + .40 * gaze.x, .40)) / vec2(.155, .185);
	stone = mix(stone, vec3(1., .975, .93), (1. - smoothstep(1. - edge * 5., 1. + edge * 5., length(z))) * smoothstep(.3, .85, gaze.z) * .95);
	stone += near_ * vec3(.62, .21, .035) * pow(sat(r), 9.) * (.30 + .70 * sat(.35 - .75 * k.y));
	float cut = edge * (1. + 1.2 * near_);
	return mix(color, stone, 1. - smoothstep(1. - cut, 1. + cut, r));
}

void main() {
	vec2 c = vec2(mix(frame.x, frame.y, screen.x * .5 + .5), mix(frame.z, frame.w, screen.y * .5 + .5));
	float ce = .98629, se = .16504; // The camera looks 9.5 degrees down.
	vec3 camera = vec3(0., 1.439 + 12.333 * se, 12.333 * ce), at = vec3(c.x, 1.439 + c.y * ce, -c.y * se);
	turn = mat3(cos(YAW), 0., sin(YAW), 0., 1., 0., -sin(YAW), 0., cos(YAW));
	vec3 rd = normalize(at - camera), ro = turn * (at - rd * 1.35);
	rd = turn * rd;
	float near_ = min(.0016, pixel * .45), t = 0., best = 9., tb = 0.;
	bool hit = false;
	for (int i = 0; i < most; i++) {
		float d = map(ro + rd * t);
		if (d < best) { best = d; tb = t; }
		if (d < near_) { hit = true; break; }
		t += max(d * .62, near_ * 2.);
		if (t > 2.9) break;
	}
	exact = DETAILED;
	if (exact) {
		if (hit) { for (int i = 0; i < 3; i++) t += map(ro + rd * t) * .8; } else best = map(ro + rd * tb);
	}
	float cover = hit ? 1. : 1. - smoothstep(near_, near_ + pixel, best);
	if (cover <= .003) { result = vec4(0.); return; }
	vec3 p = ro + rd * (hit ? t : tb);
	vec2 e = vec2(1., -1.) * (DETAILED ? .022 : .006);
	vec3 n = normalize(e.xyy * map(p + e.xyy) + e.yyx * map(p + e.yyx) + e.yxy * map(p + e.yxy) + e.xxx * map(p + e.xxx));
	vec3 plain = n;
	float y = lean(p);
	vec4 s = row(y, 0.);
	vec2 tn = tone(p), cut = vec2(0.);
	if (DETAILED) {
		float on = 1. - smoothstep(.0, .05, abs(length(vec2(p.x - s.x, (p.z - s.y) / s.w)) - s.z)), h = .020;
		cut = groove(p, s, y) * on;
		vec3 slope = vec3(groove(p + vec3(h, 0., 0.), s, y).x, groove(p + vec3(0., h, 0.), row(y + h, 0.), y + h).x, groove(p + vec3(0., 0., h), s, y).x) * on - cut.x;
		slope /= h;
		slope -= n * dot(slope, n);
		n = normalize(n + slope * .62 / (1. + .55 * length(slope)));
	}
	// The light was rendered once as a picture over the direction of the surface and its height. It stays when the body turns.
	vec3 v = transpose(turn) * n;
	float height = sat(tn.x / 2.79);
	vec3 color = textureLod(light, vec2(atan(v.x, v.z) / 6.28318 + .5, 1. - clamp(tn.x / 2.79, .01, .99)), 0.).rgb;
	// What that picture cannot know: the slope, the valley between the two tongues, the warmth of the gas.
	color *= 1. + .20 * (v.y - .12);
	color *= mix(vec3(.80, .60, .52), vec3(1.), sat(.5 + .5 * map(p + n * .16) / .16));
	color = mix(color, vec3(1., .58, .10), sat(cut.y * .62));
	vec2 mid = (p.xy - vec2(.10, .98)) / vec2(1.02, 1.20);
	float inner = exp(-dot(mid, mid) * 1.15) * pow(sat(v.z), 1.5);
	float heat = HEAT * (.62 * height * height + cut.y * 1.1 + .24 * inner) + tn.y;
	color = mix(color, mix(vec3(1., .52, .05), vec3(1., .86, .36), sat(inner * .55 + .5 * height)) * (.74 + .46 * dot(color, vec3(.30, .59, .11))), sat(heat * .92));
	color = min(color, vec3(1., .95, .72));
	// A little noise hides the steps of 8-bit color.
	color += .007 * (fract(52.982 * fract(dot(gl_FragCoord.xy, vec2(.06711056, .00583715)))) - .5);
	if (DETAILED) {
		exact = false;
		vec4 z;
		float k = smoothstep(-.10, .10, limb(p, y, 0, z) - limb(p, y, 1, z));
		vec3 a = k < .98 ? inside(p, rd, plain, color, 0) : color, b = k > .02 ? inside(p, rd, plain, color, 1) : color;
		color = mix(a, b, k);
	}
	result = vec4(eyes(p, color) * cover, cover);
}`;
