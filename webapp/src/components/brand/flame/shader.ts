import { SAMPLES, TOP } from "./form";
import { PROFILE_ROWS } from "./movement";

const PROFILE = `
const float N = ${String(SAMPLES)}., TOP = ${String(TOP)};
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
`;

// The center and surface normal of each eye are the same for every pixel.
// Sample the posed profile at the three vertices of the full-screen triangle.
export const VERTEX = `#version 300 es
precision highp float;
precision highp sampler2D;
in vec2 corner;
out vec2 screen;
uniform sampler2D profile;
uniform vec3 gaze;
uniform vec4 eye;
uniform float tilt;
flat out vec3 centers[2], normals[2];
${PROFILE}
float face(vec2 xy) {
	vec4 s = row(lean(vec3(xy, 0.)), 0.);
	float x = xy.x - s.x;
	return s.y + s.w * sqrt(max(.0001, s.z * s.z - x * x));
}
void main() {
	screen = corner;
	gl_Position = vec4(corner, 0., 1.);
	exact = true;
	for (int i = 0; i < 2; i++) {
		vec2 xy = vec2(.169 + gaze.x, eye.w + gaze.y) + (i == 0 ? -1. : 1.) * vec2(eye.z, .011 + .065 * tilt);
		vec2 h = vec2(.02, 0.);
		normals[i] = normalize(vec3(face(xy - h) - face(xy + h), face(xy - h.yx) - face(xy + h.yx), .04));
		centers[i] = vec3(xy, face(xy)) - normals[i] * eye.x * .09;
	}
}`;

/**
 * One ray per pixel walks to the surface that the profile describes. `detailed` adds what is only
 * visible in a large picture: the soft grooves, the strands inside the body, and the lit strand.
 */
export const fragment = (detailed: boolean) => `#version 300 es
precision highp float;
precision highp sampler2D;
in vec2 screen;
flat in vec3 centers[2], normals[2];
out vec4 result;
uniform sampler2D profile, light;
uniform vec4 frame;  // left, right, bottom, top of the picture in the world
uniform float pixel; // the width of one pixel in the world
uniform vec3 gaze;   // x, y, how far the eyes are open
uniform vec4 eye;    // half width, half height, half distance, height
uniform float wink;
uniform float squint; // 0 round eyes, 1 happy arcs: the oval bends up at the center
uniform float time;
uniform vec3 contact; // pointer on the picture plane and its light
uniform vec2 cap; // bottom and radius of the free flame
uniform bool flaring; // a third tongue on release
uniform float warmth; // multiplier on the heat of the gas: 1 is the calm flame
uniform vec2 view;    // yaw and pitch of the camera, in radians
uniform int most;
const bool DETAILED = ${String(detailed)};
const int LIMBS = ${String(PROFILE_ROWS / 2)};
const float HEAT = .21, JOIN = .22, GROOVES = 23.;
mat3 turn;
${PROFILE}
float limb(vec3 p, float y, int k, out vec4 s) {
	s = row(y, float(2 * k));
	float w = max(s.w, .3);
	vec2 delta = vec2(p.x - s.x, (p.z - s.y) / w);
	float radial = length(delta) - s.z;
	if (k == 3 && y < cap.x + cap.y) {
		float h = y - cap.x;
		float sphere = length(vec3(delta, h - cap.y)) - cap.y;
		return mix(sphere, radial, smoothstep(.1 * cap.y, cap.y, h)) * w;
	}
	return radial * w;
}
float join(float a, float b) { float h = max(JOIN - abs(a - b), 0.) / JOIN; return min(a, b) - h * h * h * JOIN / 6.; }
float map(vec3 p) {
	float y = lean(p);
	vec4 s;
	float body = limb(p, max(.04, y), 0, s);
	// At the foot the radius changes too fast for a radial step. Close the last
	// ring with a paraboloid and measure vertical distance instead.
	if (y < .14) {
		float radius = 1. + body / (s.w * s.z);
		float foot = (max(.04, y) + .01) * radius * radius - (y + .01);
		return mix(foot, body, smoothstep(.04, .14, y));
	}
	float flame = join(body, limb(p, y, 1, s));
	if (flaring) flame = join(flame, limb(p, y, 2, s));
	if (cap.y > .001) flame = join(flame, limb(p, y, 3, s));
	return flame;
}
// The height for the color, and the warmth, of the limb that is near.
vec2 tone(vec3 p) {
	float y = lean(p), sum = 0.;
	vec2 v = vec2(0.);
	vec4 s;
	for (int k = 0; k < LIMBS; k++) {
		if ((k == 2 && !flaring) || (k == 3 && cap.y <= .001)) continue;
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
	if (s.z <= .004) return color;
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
			// One strand of the body catches the light.
			float u = a + twist(m.z) * .55 + .5, d = abs(atan(sin(u), cos(u))) * rr;
			// A pixel spans more of the shell as the view approaches a tangent.
			float w = mix(.013, .006, sat(m.z / 2.6)), f = max(w, pixel * 1.2 / max(.18, -dot(n, rd)));
			line += graze * (exp(-d * d / (f * f)) * w / f + .20 * exp(-d * d / (w * w * 60.))) * (1. - smoothstep(2.7, 3.6, m.z));
		}
		v0 = v1;
	}
	vec3 c = color * mix(vec3(1.), vec3(.97, .89, .84) + vec3(.08, .27, .24) * sat(deep * 1.1), .7975) + vec3(1., .66, .28) * silk * .0715;
	// The strand pinches to isolated bright dots at the foot and at grazing angles.
	float visible = smoothstep(.04, .30, h0) * smoothstep(.09, .43, -dot(n, rd));
	c = mix(mix(color, c, thin), vec3(1., .93, .72), sat(line) * visible * .9 * smoothstep(0., .05, thin));
	return min(c, vec3(1., .95, .76));
}

// Sweep a unit sphere along a circular arc in eye space. At rest the arc
// shrinks to a point. Its two round ends stay round through the whole blink.
vec3 fromArc(vec3 q, float radius) {
	vec2 v = q.xy + vec2(0., .62 * radius);
	vec2 edge = vec2(.9, sqrt(1. - .9 * .9));
	vec2 nearest = abs(v.x) * edge.y > v.y * edge.x
		? vec2(v.x < 0. ? -edge.x : edge.x, edge.y)
		: v / max(length(v), .00001);
	return vec3(v - radius * nearest, q.z);
}

// Trace the eyes separately so a bead can extend past the outline of the face.
vec4 eyes(vec3 ro, vec3 rd, out float depth, out vec3 surface) {
	vec4 layer = vec4(0.);
	depth = 10.;
	surface = vec3(0.);
	for (int i = 0; i < 2; i++) {
		vec3 offset = ro - centers[i];
		float t = -dot(offset, rd);
		vec3 closest = offset + rd * t;
		if (length(closest) > max(eye.x, eye.y * gaze.z) * 1.4 + pixel) continue;

		vec3 forward = normals[i], right = normalize(vec3(forward.z, 0., -forward.x));
		mat3 basis = mat3(right, cross(forward, right), forward);
		float closing = max(0., i == 0 ? -wink : wink);
		float open = max(.13, gaze.z * (1. - .58 * closing));
		float squeeze = mix(squint, 1., smoothstep(.42, .95, closing));
		// Flatten the lids before bending the corners into a smile.
		float curve = squeeze * smoothstep(.37, .88, squeeze);
		vec3 size = vec3(eye.x * (1. - .68 * curve), max(.018, eye.y * open * (1. - .84 * smoothstep(.0, .85, squeeze))),
			eye.x * mix(.4, .82, smoothstep(.1, .9, open) * (1. - curve)));
		float radius = (eye.x / size.x - 1.) / .9;
		vec3 ray = (rd * basis) / size, origin = (closest * basis) / size;
		float scale = length(ray);
		ray /= scale;
		float along = -dot(origin, ray);
		vec3 mid = origin + ray * along;
		float travel = -1. - radius;
		float coverage = 0., nearest = 10.;
		vec3 normal = vec3(0.);
		// At each step the closest point on the arc gives a sphere. Project
		// its edge onto the pixel and solve the front intersection analytically.
		for (int j = 0; j < 20; j++) {
			vec3 delta = fromArc(mid + ray * travel, radius);
			float d = length(delta) - 1.;
			vec3 lateral = delta - ray * dot(delta, ray);
			float r = length(lateral);
			float width = max(.001, .78 * pixel * length(lateral / size) / max(.001, r));
			float sampleCover = 1. - smoothstep(1. - width, 1. + width, r);
			float chord = sqrt(max(0., 1. - r * r));
			float front = travel - dot(delta, ray) - chord;
			float z = t + (along + front) / scale;
			if (sampleCover > coverage || (sampleCover == coverage && z < nearest)) {
				normal = lateral - ray * chord;
				nearest = z;
				coverage = sampleCover;
			}
			if (radius < .001 || d < .001 || travel > 1. + radius) break;
			travel += max(d, .05);
		}
		if (coverage <= .001 || nearest >= depth) continue;
		depth = nearest;
		surface = basis * normalize(normal / size);
		// Shade in sphere space so the highlight stays broad on a tall, shallow bead.
		vec3 n = basis * normalize(normal);
		vec3 up = turn * vec3(0., cos(view.y), -sin(view.y));
		vec3 across = turn[0];
		vec2 k = vec2(dot(n, across), dot(n, up));
		float shine = smoothstep(.18, .8, open) * (1. - smoothstep(.0, .66, squeeze));
		vec3 stone = vec3(.040, .030, .065);
		stone += shine * (vec3(.29, .28, .36) * blob(k, vec2(-.31, .29), vec2(.32, .29))
			+ vec3(.14, .13, .18) * blob(k, vec2(.60, .12), vec2(.18, .42))
			+ vec3(.26, .105, .045) * blob(k, vec2(.04, -.74), vec2(.64, .24)));
		float blur = .78 * pixel / eye.x;
		float glint = 1. - smoothstep(.19 - blur, .19 + blur, length((k - vec2(-.27, .35)) * vec2(1., 1.58)));
		stone = mix(stone, vec3(1., .985, .955), shine * glint);
		layer = vec4(stone, 1.) * coverage;
	}
	return layer;
}

void main() {
	vec2 c = vec2(mix(frame.x, frame.y, screen.x * .5 + .5), mix(frame.z, frame.w, screen.y * .5 + .5));
	float ce = cos(view.y), se = sin(view.y);
	vec3 camera = vec3(0., 1.439 + 12.333 * se, 12.333 * ce), at = vec3(c.x, 1.439 + c.y * ce, -c.y * se);
	turn = mat3(cos(view.x), 0., sin(view.x), 0., 1., 0., -sin(view.x), 0., cos(view.x));
	// From above or below, the top and the foot stand farther in front of the picture plane and behind it.
	float reach = 1.35 + 1.7 * max(0., abs(se) - .16504);
	vec3 rd = normalize(at - camera), ro = turn * (at - rd * reach);
	rd = turn * rd;
	float near_ = min(.0016, pixel * .45), t = 0., best = 9., tb = 0.;
	bool hit = false;
	for (int i = 0; i < most; i++) {
		float d = map(ro + rd * t);
		if (d < best) { best = d; tb = t; }
		if (d < near_) { hit = true; break; }
		t += max(d * .62, near_ * 2.);
		if (t > 2. * reach + .2) break;
	}
	exact = DETAILED;
	if (hit && exact) {
		for (int i = 0; i < 3; i++) t += map(ro + rd * t) * .8;
	}
	vec3 p = ro + rd * (hit ? t : tb);
	float eyeDepth; vec3 eyeNormal;
	vec4 beads = eyes(ro, rd, eyeDepth, eyeNormal);
	if (!hit && best > 6. * pixel) { result = beads; return; }
	vec2 e = vec2(1., -1.) * (DETAILED ? .022 : .006);
	vec3 gradient = (e.xyy * map(p + e.xyy) + e.yyx * map(p + e.yyx)
		+ e.yxy * map(p + e.yxy) + e.xxx * map(p + e.xxx)) / (4. * e.x * e.x);
	vec3 n = normalize(gradient);
	float cover = 1.;
	if (!hit || -dot(rd, n) < .35) {
		// Near a tangent, fit a parabola along the ray to find how far the pixel center
		// passes inside or outside. The profile measures radial distance, even on steep slopes.
		float h = .55 * sqrt(pixel);
		float before = map(p - h * rd), center = map(p), after = map(p + h * rd);
		float offset = clamp(.5 * (before - after) / max(before + after - 2. * center, .000001), -3., 3.);
		float closest = min(min(center, after), map(p + h * offset * rd));
		float width = pixel * max(.3, length(gradient));
		cover = 1. - smoothstep(-.78 * width, .78 * width, closest);
		// A ray can skim one tongue and still pass through the other.
		if (hit && cover < 1. && p.y > 1.) {
			exact = false;
			float travel = h * 2.;
			for (int i = 0; i < 16; i++) {
				float next = map(p + rd * travel);
				if (next < -pixel) { cover = 1.; break; }
				travel += max(h, .62 * next);
				if (travel > 2. * reach - t + .2) break;
			}
			exact = DETAILED;
		}
		if (cover <= .003) { result = beads; return; }
	}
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
	// The light was rendered once as a picture over the direction of the surface, seen from the camera, and its height.
	// The lamps stand with the camera, so the body turns under them.
	vec3 v = transpose(turn) * n;
	float height = sat(tn.x / 2.79);
	vec3 color = textureLod(light, vec2(atan(v.x, v.z) / 6.28318 + .5, 1. - clamp(tn.x / 2.79, .01, .99)), 0.).rgb;
	// What that picture cannot know: the slope, the valley between the two tongues, the warmth of the gas.
	color *= 1. + .20 * (v.y - .12);
	color *= mix(vec3(.80, .60, .52), vec3(1.), sat(.5 + .5 * map(p + n * .16) / .16));
	color = mix(color, vec3(1., .58, .10), sat(cut.y * .62));
	vec2 mid = (p.xy - vec2(.10, .98)) / vec2(1.02, 1.20);
	float inner = exp(-dot(mid, mid) * 1.15) * pow(sat(v.z), 1.5);
	float heat = HEAT * warmth * (.62 * height * height + cut.y * 1.1 + .24 * inner) + tn.y;
	color = mix(color, mix(vec3(1., .52, .05), vec3(1., .86, .36), sat(inner * .55 + .5 * height)) * (.74 + .46 * dot(color, vec3(.30, .59, .11))), sat(heat * .92));
	color += (warmth - 1.) * vec3(.035, .21, .075) * inner;
	color = clamp(color, vec3(0.), vec3(1., .95, .72));
	// A little noise hides the steps of 8-bit color.
	color += .007 * (fract(52.982 * fract(dot(gl_FragCoord.xy, vec2(.06711056, .00583715)))) - .5);
	if (DETAILED) {
		exact = false;
		vec4 z;
		float side = limb(p, y, 1, z);
		int index = 1;
		if (flaring) {
			float other = limb(p, y, 2, z);
			if (other < side) { side = other; index = 2; }
		}
		if (cap.y > .001) {
			float other = limb(p, y, 3, z);
			if (other < side) { side = other; index = 3; }
		}
		float k = smoothstep(-.10, .10, limb(p, y, 0, z) - side);
		vec3 a = k < .98 ? inside(p, rd, plain, color, 0) : color, b = k > .02 ? inside(p, rd, plain, color, index) : color;
		color = mix(a, b, k);
	}
	// Keep the warmth local to the point of contact.
	vec2 delta = c - contact.xy;
	color += vec3(.11, .13, .04) * contact.z * exp(-dot(delta, delta) * 5.);
	vec4 body = vec4(min(vec3(1.), color), 1.) * cover;
	// Where the bead meets the cheek, convert the depth gap into a screen
	// distance with the two surface slopes. Blend the two depth orders.
	float front = 1.;
	if (beads.a > 0.) {
		vec3 slope = plain / max(.23, -dot(plain, rd)) - eyeNormal / max(.23, -dot(eyeNormal, rd));
		float width = pixel * .78 * clamp(length(slope), .1, 2.5);
		front = smoothstep(-width, width, (hit ? t : tb) - eyeDepth);
	}
	result = beads * (1. - cover * (1. - front)) + body * (1. - beads.a * front);
}`;

/** Project the velocity as well as the position so each streak follows its arc as the camera turns. */
export const EMBER_VERTEX = `#version 300 es
layout(location = 0) in vec3 place;
layout(location = 1) in vec2 spark; // radius, heat
layout(location = 2) in vec4 velocity; // xyz and curl
uniform vec4 frame;
uniform float pixel;
uniform vec2 view;
out float heat;
out vec2 direction;
out float stretch;
out float softness;
out float curl;
vec2 project(vec3 p) {
	float across = cos(view.x) * p.x + sin(view.x) * p.z, toward = cos(view.x) * p.z - sin(view.x) * p.x;
	return vec2(across, p.y * cos(view.y) - toward * sin(view.y));
}
void main() {
	vec2 c = project(place - vec3(0., 1.439, 0.));
	vec2 v = project(velocity.xyz);
	curl = velocity.w;
	float speed = length(v);
	direction = speed > .001 ? v / speed : vec2(0., 1.);
	stretch = 1.85 + min(1.7, speed * .62);
	float radius = max(1.05, spark.x / pixel);
	softness = .65 / radius;
	gl_PointSize = 9. * radius;
	gl_Position = vec4((c - frame.xz) / (frame.yw - frame.xz) * 2. - 1., 0., 1.);
	// Extinguish sparks before they cross the edge of the transparent canvas.
	vec2 margin = min(c - frame.xz, frame.yw - c);
	heat = spark.y * smoothstep(.08, .42, min(margin.x, margin.y));
}`;

export const EMBER_FRAGMENT = `#version 300 es
precision highp float;
in float heat;
in vec2 direction;
in float stretch;
in float softness;
in float curl;
out vec4 result;
void main() {
	vec2 p = (gl_PointCoord - .5) * vec2(9., -9.);
	float along = dot(p, direction) / stretch;
	float across = dot(p, vec2(direction.y, -direction.x));
	// A small lick has the same round root and swept tip as the free flame.
	float u = clamp(.5 + .5 * along, 0., 1.);
	float bend = across - curl * u * u * 1.12 + .18 * sin(6.28 * u);
	float r = length(vec2(bend * (.68 + 1.36 * u), along + .02));
	float edge = max(softness, .5 * fwidth(r));
	float core = 1. - smoothstep(.91 - edge, .91 + edge, r);
	float halo = exp(-.32 * dot(p, p));
	float light = (1. - smoothstep(.1, .95, r)) * heat;
	vec3 color = mix(vec3(.94, .19, .035), vec3(1., .64, .11), heat * (.46 + .54 * u));
	color = mix(color, vec3(1., .93, .57), light);
	float alpha = heat * min(1., core + .22 * halo);
	result = vec4(color, 1.) * alpha;
}`;
