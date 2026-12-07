import assert from "node:assert/strict";
import { existsSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import {
	sandboxIcmpUnitText,
	apply,
	applyAction,
	armRecovery,
	blockedByBuiltInRules,
	bootGuardRules,
	confirm,
	conflictingSnapshot,
	declarationDrift,
	evaluateFirewall,
	liveDrift,
	publicInterface,
	recoveryCommand,
	recoveryFilter,
	renderPolicyMetrics,
	requireFreshSshConnection,
	restoreUfw,
	reversePathDrift,
	rulesFor,
	sandboxIcmpDrift,
	sandboxIcmpScript,
	sandboxIcmpTable,
	savedDrift,
	settingsDrift,
	sshStartedAt,
	ufwArgs,
} from "./host-firewall.ts";

const base = {
	sshVpnCidrs: ["192.0.2.0/24", "2001:0DB8:1::/64"],
	monitoringAddresses: ["198.51.100.4", "2001:db8:2::4"],
};
const k3sPolicy = {
	...base,
	k3s: true,
	http3: false,
	podCidrs: ["10.42.0.0/16"],
	serviceCidrs: ["10.43.0.0/16"],
};

const shared = [
	"allow from 192.0.2.0/24 to any port 22 proto tcp",
	"allow from 2001:db8:1::/64 to any port 22 proto tcp",
	"allow from 198.51.100.4/32 to any port 9100 proto tcp",
	"allow from 2001:db8:2::4/128 to any port 9100 proto tcp",
	"allow 80/tcp",
	"allow 443/tcp",
];

void test("k3s hosts allow only web, restricted services, and the k3s networks", () => {
	assert.deepEqual(
		rulesFor(k3sPolicy).map((rule) => ufwArgs(rule).join(" ")),
		[...shared, "allow in on cni0", "allow in on flannel.1"],
	);
});

void test("a host proxy adds only 443/udp", () => {
	assert.deepEqual(
		rulesFor({ ...base, k3s: false, http3: true }).map((rule) => ufwArgs(rule).join(" ")),
		[...shared, "allow 443/udp"],
	);
});

void test("rejects malformed addresses, default routes and missing VPN networks", () => {
	const config = { ...base, k3s: false, http3: true };
	for (const invalid of [
		{ sshVpnCidrs: ["0.0.0.0/0", "2001:db8:1::/64"] },
		{ sshVpnCidrs: ["192.0.2.2/24", "2001:db8:1::/64"] },
		{ sshVpnCidrs: ["192.0.2.0/24", "2001:db8::/129"] },
		{ sshVpnCidrs: ["<vpn-range>"] },
		{ sshVpnCidrs: [] },
		{ monitoringAddresses: ["198.51.100.4/24", "2001:db8:2::4"] },
		{ monitoringAddresses: ["198.51.100.4", "::ffff:192.0.2.4"] },
		{ monitoringAddresses: ["198.51.100.4", "fe80::4%eth0"] },
		{ monitoringAddresses: ["198.51.100.4", "2001:db8:2::4", "2001:db8:2::5"] },
		{ http3: "false" },
		{ extra: true },
	]) {
		assert.throws(() => rulesFor({ ...config, ...invalid }));
	}
});

void test("an address family with no VPN or monitoring source gets only the web rules", () => {
	assert.deepEqual(
		rulesFor({ sshVpnCidrs: ["192.0.2.0/24"], monitoringAddresses: [], k3s: false, http3: false }),
		[
			{ family: 4, source: "192.0.2.0/24", port: 22, protocol: "tcp" },
			{ port: 80, protocol: "tcp" },
			{ port: 443, protocol: "tcp" },
		],
	);
});

const matches = () => true;

void test("apply keeps the original recovery deadline on retry and refuses outstanding recovery", () => {
	assert.equal(applyAction(false, false, "inactive", matches), "unchanged");
	assert.equal(
		applyAction(false, false, "inactive", () => false),
		"arm",
	);
	assert.equal(applyAction(true, false, "inactive", matches), "retry");
	assert.throws(() => applyAction(true, true, "inactive", matches), /awaiting confirmation/u);
	for (const service of ["active", "activating"]) {
		assert.throws(() => applyAction(false, false, service, matches), /awaiting confirmation/u);
	}
});

function procStat(pid: number, name: string, parent: number, ticks: number) {
	// Start time is field 22. Populate the preceding fields so an off-by-one reads a different value.
	return `${pid} (${name}) S ${parent} ${Array.from({ length: 17 }, (_, index) => index).join(" ")} ${ticks} 0\n`;
}

void test("confirmation uses the TCP connection age, including for multiplexed SSH", () => {
	for (const session of ["sshd", "sshd-session"]) {
		const ancestry = new Map([
			[51, procStat(51, "sudo", 50, 12_000)],
			[50, procStat(50, "shell (new)", 40, 11_500)],
			[40, procStat(40, session, 20, 10_100)],
			[20, procStat(20, session, 10, 10_000)],
			[10, procStat(10, "sshd", 1, 500)],
		]);
		const startedAt = () => sshStartedAt(51, 100, (pid) => ancestry.get(pid) ?? "");
		assert.equal(startedAt(), 100);
		assert.throws(() => requireFreshSshConnection(110, startedAt), /new SSH connection/u);
		assert.throws(() => requireFreshSshConnection(100, startedAt), /new SSH connection/u);
		assert.doesNotThrow(() => requireFreshSshConnection(99.99, startedAt));
	}
});

void test("a detached terminal cannot confirm a firewall change", () => {
	assert.throws(
		() => sshStartedAt(50, 100, (pid) => procStat(pid, "tmux: server", 1, 11_500)),
		/Cannot verify the age/u,
	);
});

void test("the recovery unit runs the saved script under the same lock as apply", () => {
	assert.deepEqual(recoveryCommand("/run/firewall-test-recovery"), [
		"/usr/bin/flock",
		"/run/hephaestus-host-firewall.lock",
		process.execPath,
		path.join("/run/firewall-test-recovery", "host-firewall.ts"),
		"--restore-ufw",
	]);
});

void test("emergency recovery puts the VPN-only guard before existing accepts", () => {
	const ipv4 = recoveryFilter(
		4,
		[
			{ family: 4, source: "192.0.2.0/24", port: 22, protocol: "tcp" },
			{ family: 6, source: "2001:db8:1::/64", port: 22, protocol: "tcp" },
		],
		"-A INPUT -p tcp --dport 6443 -j ACCEPT\n-A INPUT -j HEPHAESTUS-RECOVERY",
	);
	assert.match(ipv4, /^-P INPUT DROP$/mu);
	assert.match(ipv4, /^-P FORWARD DROP$/mu);
	assert.match(ipv4, /^-D INPUT -j HEPHAESTUS-RECOVERY$/mu);
	assert.match(ipv4, /^-I INPUT 1 -j HEPHAESTUS-RECOVERY$/mu);
	assert.match(
		ipv4,
		/^-A HEPHAESTUS-RECOVERY -s 192\.0\.2\.0\/24 -p tcp -m tcp --dport 22 -j ACCEPT$/mu,
	);
	assert.match(ipv4, /^-A HEPHAESTUS-RECOVERY -j DROP$/mu);
	assert.match(ipv4, /--ctstate RELATED,ESTABLISHED --ctdir REPLY -j ACCEPT/u);
	assert.match(ipv4, /--icmp-type 3\/4 -j ACCEPT/u);
	assert.doesNotMatch(ipv4, /6443|2001:db8|--dport (?:80|443)|-i (?:cni0|flannel\.1)/u);
	const ipv6 = recoveryFilter(
		6,
		[{ family: 6, source: "2001:db8:1::/64", port: 22, protocol: "tcp" }],
		"",
	);
	assert.match(ipv6, /^-A HEPHAESTUS-RECOVERY -p ipv6-icmp --icmpv6-type 135 -j ACCEPT$/mu);
	assert.match(
		ipv6,
		/^-A HEPHAESTUS-RECOVERY -s 2001:db8:1::\/64 -p tcp -m tcp --dport 22 -j ACCEPT$/mu,
	);
});

void test("the rebuild guard admits declared traffic and leaves k3s forwarding to its network policies", () => {
	const rules = rulesFor(k3sPolicy);
	for (const family of [4, 6] as const) {
		const guard = recoveryFilter(family, rules, "");
		const loopbackDrop = guard.indexOf(
			`-A HEPHAESTUS-RECOVERY -d ${family === 4 ? "127.0.0.0/8" : "::1/128"} -j DROP`,
		);
		assert.ok(loopbackDrop > guard.indexOf("-A HEPHAESTUS-RECOVERY -i lo -j ACCEPT"));
		assert.ok(loopbackDrop < guard.indexOf("-A HEPHAESTUS-RECOVERY -i cni0 -j ACCEPT"));
		assert.match(
			guard,
			/^-A HEPHAESTUS-RECOVERY -m conntrack --ctstate RELATED,ESTABLISHED -j ACCEPT$/mu,
		);
		assert.match(guard, /^-A HEPHAESTUS-RECOVERY -p tcp -m tcp --dport 80 -j ACCEPT$/mu);
		assert.match(guard, /^-A HEPHAESTUS-RECOVERY -p tcp -m tcp --dport 443 -j ACCEPT$/mu);
		assert.match(guard, /^-A HEPHAESTUS-RECOVERY -i cni0 -j ACCEPT$/mu);
		assert.match(guard, /^-A HEPHAESTUS-RECOVERY-FORWARD -i flannel\.1 -j RETURN$/mu);
		assert.match(
			guard,
			/^-A HEPHAESTUS-RECOVERY-FORWARD -p tcp -m conntrack --ctstate DNAT --ctdir ORIGINAL --ctorigdstport 443 -j RETURN$/mu,
		);
		assert.match(guard, /^-A HEPHAESTUS-RECOVERY-FORWARD -j DROP$/mu);
		assert.doesNotMatch(guard, /6443|(?:-p udp ).*443/u);
	}
});

function wanted(rules: ReturnType<typeof rulesFor>) {
	return rules.map((rule) => ufwArgs(rule).join(" "));
}

function guardRules(input: string) {
	return input.split("\n").filter((line) => line.startsWith("-A HEPHAESTUS-RECOVERY"));
}

function assertEmergencyGuards(guards: Map<string, string>, includesConfirmedVpn: boolean) {
	assert.equal(guards.size, 2);
	const ipv4 = guards.get("/usr/sbin/iptables") ?? "";
	const ipv6 = guards.get("/usr/sbin/ip6tables") ?? "";
	assert.match(ipv4, /192\.0\.2\.0\/24 .*--dport 22 -j ACCEPT/u);
	assert.match(ipv6, /2001:db8:1::\/64 .*--dport 22 -j ACCEPT/u);
	if (includesConfirmedVpn) {
		assert.match(ipv4, /198\.51\.100\.128\/25 .*--dport 22 -j ACCEPT/u);
	}
	for (const filter of [ipv4, ipv6]) {
		assert.match(filter, /--ctstate RELATED,ESTABLISHED --ctdir REPLY -j ACCEPT/u);
		assert.doesNotMatch(filter, /--dport (?:80|443) /u);
	}
}

function readTestChange(file: string) {
	const data: unknown = JSON.parse(readFileSync(file, "utf8"));
	assert.ok(
		typeof data === "object" && data !== null && "id" in data && typeof data.id === "string",
	);
	return {
		id: data.id,
		started: "started" in data ? data.started : undefined,
		changedAt: "changedAt" in data ? data.changedAt : undefined,
		policy: "policy" in data ? data.policy : undefined,
	};
}

const reversePathFile = "/etc/sysctl.d/99-hephaestus-public-rp-filter.conf";
const strictSysctl = "net/ipv4/conf/all/rp_filter = 0\nnet/ipv4/conf/eth0/rp_filter = 1\n";

function reversePathFixture(
	config: unknown = {},
	{
		all = "0",
		device = "1",
		persisted = strictSysctl,
		route = "default dev eth0",
	}: {
		all?: string;
		device?: string;
		persisted?: string | null;
		route?: string;
	} = {},
) {
	return reversePathDrift(
		config,
		() => route,
		(file) => {
			switch (file) {
				case "/proc/sys/net/ipv4/conf/all/rp_filter": {
					return all;
				}
				case "/proc/sys/net/ipv4/conf/eth0/rp_filter": {
					return device;
				}
				case reversePathFile: {
					if (persisted !== null) {
						return persisted;
					}
					throw new Error("No persisted reverse-path settings.");
				}
				default: {
					assert.fail(`Unexpected read: ${file}`);
				}
			}
		},
	);
}

function testFirewallState(
	rules: ReturnType<typeof rulesFor>,
	bootGuardActive = false,
): Parameters<typeof evaluateFirewall>[0] {
	const filters = (family: 4 | 6, fixture: string[]) => {
		const chain = family === 4 ? "ufw-user-input" : "ufw6-user-input";
		const selected = rules.filter((rule) => rule.family === undefined || rule.family === family);
		const port = ({ protocol, port: number }: (typeof rules)[number], live: boolean) =>
			protocol === undefined
				? ""
				: ` -p ${protocol}${live ? ` -m ${protocol}` : ""} --dport ${String(number)}`;
		const source = ({ source: network }: (typeof rules)[number]) =>
			network === undefined ? "" : ` -s ${network}`;
		const device = ({ device: interfaceName }: (typeof rules)[number]) =>
			interfaceName === undefined ? "" : ` -i ${interfaceName}`;
		return {
			saved: selected
				.map((rule) => `-A ${chain}${device(rule)}${port(rule, false)}${source(rule)} -j ACCEPT`)
				.join("\n"),
			live: [
				...fixture.filter((line) => !line.startsWith(`-A ${chain} `)),
				...selected.map(
					(rule) => `-A ${chain}${source(rule)}${device(rule)}${port(rule, true)} -j ACCEPT`,
				),
			],
		};
	};
	return {
		defaultSettings:
			"IPV6=yes\nDEFAULT_INPUT_POLICY=DROP\nDEFAULT_OUTPUT_POLICY=ACCEPT\nDEFAULT_FORWARD_POLICY=DROP",
		ufwConfig: "ENABLED=yes",
		ufwUnit: "enabled",
		persistenceProblem: null,
		bootGuardActive,
		reversePath: reversePathFixture(),
		sandboxIcmp: [],
		filters: { 4: filters(4, k3sV4), 6: filters(6, k3sV6) },
	};
}

function rejectMutation(): never {
	assert.fail("Apply attempted a mutation.");
}

void test("apply refuses reverse-path drift before arming", () => {
	const config = k3sPolicy;
	const runtime = {
		directory: "/unused",
		pending: "/unused/pending",
		confirmed: "/unused/confirmed",
		config: "/unused/config",
		bootGuard: "/unused/boot-guard",
		sandboxIcmp: "/unused/sandbox-icmp.nft",
		defaultsPath: "/unused/defaults",
		execute: rejectMutation,
		drift: rejectMutation,
		unitState: rejectMutation,
		snapshotDrift: () => null,
		sshConnection: () => 90,
		uptime: () => 100,
		reversePathDrift: () => reversePathFixture(config, { all: "2" }),
	};
	assert.throws(
		() => apply(config, rulesFor(config), runtime),
		/Set strict IPv4 reverse-path filtering/u,
	);
	assert.throws(
		() =>
			apply(config, rulesFor(config), {
				...runtime,
				reversePathDrift: () => reversePathFixture(config, { persisted: null }),
			}),
		/No persisted reverse-path settings/u,
	);
});

for (const scenario of [
	"restore",
	"first apply",
	"verification fails",
	"loose during restore",
	"default route missing during restore",
	"snapshot enabled during restore",
	"missing config on restore",
	"service unloaded",
	"stop fails",
	"schedule rejected",
	"partial apply",
	"timer expires",
	"late confirm",
	"baseline matches",
	"backup collision",
	"unreadable pending",
	"unreadable first pending",
	"unreadable without VPN",
	"unowned INPUT",
	"unowned FORWARD",
	"unstarted change",
] as const) {
	void test(`recovery handles ${scenario}`, (t) => {
		const directory = mkdtempSync(path.join(tmpdir(), "host-firewall-recovery-"));
		t.after(() => rmSync(directory, { recursive: true, force: true }));
		const configured = { ...base, k3s: false, http3: false };
		const previous = {
			...configured,
			http3: true,
			publicInterface: "eth0",
			sshVpnCidrs: ["198.51.100.128/25", base.sshVpnCidrs[1]],
		};
		const change = { id: "new", policy: configured };
		const policies: string[][] = [];
		const guards = new Map<string, string>();
		const calls: string[] = [];
		let shouldReject = scenario === "schedule rejected";
		let shouldFail = scenario === "partial apply";
		let collision = scenario === "backup collision";
		let waiting = false;
		let bootLoads = 0;
		let bootFilterLoaded = false;
		let armed = 0;
		let sshAge = 90;
		let hostPrerequisiteFixed = false;
		const foreignRule =
			new Map([
				["unowned INPUT", "-A INPUT -s 203.0.113.9/32 -j ACCEPT"],
				["unowned FORWARD", "-A FORWARD -j DROP"],
			]).get(scenario) ?? "";
		const reset = () => {
			assert.equal(guards.size, 2);
			assert.equal(readTestChange(runtime.pending).started, true);
			assert.ok(existsSync(runtime.bootGuard));
			if (collision) {
				collision = false;
				throw new Error("ERROR: '/etc/ufw/user.rules.20261124_153002' already exists. Aborting");
			}
			policies.push([]);
			calls.push("reset");
		};
		const stop = (unit: string | undefined) => {
			assert.equal(readTestChange(runtime.confirmed).id, readTestChange(runtime.pending).id);
			calls.push("stop");
			if (
				unit?.endsWith(".service") === true &&
				["stop fails", "service unloaded"].includes(scenario)
			) {
				throw new Error("could not stop service");
			}
		};
		const bootFilterAction = (target: string | undefined, input: string | undefined) => {
			// The sandbox ICMP table loads beside the boot guard and leaves it as it is.
			if (/sandbox[-_]icmp/u.test(input ?? target ?? "")) {
				return;
			}
			bootFilterLoaded = target === runtime.bootGuard;
			if (bootFilterLoaded) {
				assert.match(
					readFileSync(runtime.bootGuard, "utf8"),
					/hook input priority -5; policy drop;/u,
				);
				bootLoads += 1;
			}
		};
		const verifyUnreadableRecovery = () => {
			writeFileSync(runtime.pending, "Unreadable declaration");
			if (scenario === "unreadable without VPN") {
				assert.throws(() => restoreUfw(runtime), /Cannot recover SSH without a valid VPN/u);
				assert.equal(guards.size, 0);
				assert.equal(bootLoads, 0);
				return;
			}
			assert.throws(() => restoreUfw(runtime), /emergency guards are active/u);
			assert.equal(guards.size, 2);
			assert.equal(bootLoads, 1);
			assert.match(
				guards.get("/usr/sbin/iptables") ?? "",
				/192\.0\.2\.0\/24 .*--dport 22 -j ACCEPT/u,
			);
		};
		const runtime = {
			directory: path.join(directory, "recovery"),
			pending: path.join(directory, "pending.json"),
			confirmed: path.join(directory, "confirmed.json"),
			config: path.join(directory, "config.json"),
			bootGuard: path.join(directory, "boot.nft"),
			sandboxIcmp: path.join(directory, "sandbox-icmp.nft"),
			defaultsPath: path.join(directory, "defaults"),
			snapshotDrift: () => null,
			reversePathDrift: reversePathFixture,
			uptime: () => 100,
			sshConnection: () => sshAge,
			unitState(_unit: string, property: string) {
				if (property === "SubState") {
					return waiting ? "waiting" : "dead";
				}
				if (property === "LoadState") {
					return scenario === "service unloaded" ? "not-found" : "loaded";
				}
				if (property === "UnitFileState") {
					return "enabled";
				}
				return "inactive";
			},
			execute(command: string, args: string[], input?: string) {
				if (command === "/usr/bin/systemd-run") {
					assert.deepEqual(args.slice(-5), recoveryCommand(runtime.directory));
					if (shouldReject) {
						throw new Error("schedule rejected");
					}
					armed += 1;
					waiting = true;
				} else if (command.endsWith("-restore")) {
					assert.ok(typeof input === "string" && input.includes("-P INPUT DROP"));
					guards.set(command.slice(0, -"-restore".length), input);
				} else if (args.includes("-S")) {
					return guards.has(command)
						? "-P INPUT DROP\n-P FORWARD DROP\n-A INPUT -j HEPHAESTUS-RECOVERY\n-A FORWARD -j HEPHAESTUS-RECOVERY-FORWARD"
						: foreignRule;
				} else if (args.includes("-X")) {
					if (args.at(-1) === "HEPHAESTUS-RECOVERY-FORWARD") {
						guards.delete(command);
					}
				} else if (command === "/usr/sbin/ufw" && args.includes("reset")) {
					reset();
				} else if (command === "/usr/bin/sleep") {
					assert.deepEqual(args, ["1"]);
					calls.push("wait for backup filename");
				} else if (command === "/usr/sbin/ufw" && args[0] === "allow") {
					if (shouldFail && args[1] === "443/tcp") {
						shouldFail = false;
						throw new Error("injected partial apply failure");
					}
					policies.at(-1)?.push(args.join(" "));
				} else if (args.includes("stop")) {
					stop(args.at(-1));
				} else if (command === "/usr/sbin/nft" && args[0] === "--file") {
					bootFilterAction(args.at(-1), input);
				}
				return "";
			},
			drift(rules: ReturnType<typeof rulesFor>, guarded?: boolean, policy?: unknown) {
				if (scenario === "missing config on restore") {
					assert.deepEqual(policy, previous);
				}
				if (guarded !== true) {
					if (policies.length > 0) {
						assert.equal(guards.size, 0);
						calls.push("verify live");
					}
					const matchesRules =
						scenario === "baseline matches" ||
						JSON.stringify(policies.at(-1)) === JSON.stringify(wanted(rules));
					return evaluateFirewall(
						testFirewallState(matchesRules ? rules : [], bootFilterLoaded),
						rules,
					);
				}
				assert.equal(guards.size, 2);
				assert.deepEqual(
					guardRules(guards.get("/usr/sbin/iptables") ?? ""),
					guardRules(recoveryFilter(4, rules, "")),
				);
				assert.deepEqual(
					guardRules(guards.get("/usr/sbin/ip6tables") ?? ""),
					guardRules(recoveryFilter(6, rules, "")),
				);
				assert.deepEqual(policies.at(-1), wanted(rules));
				calls.push("verify");
				if (scenario === "timer expires") {
					waiting = false;
				}
				const state = testFirewallState(rules, bootFilterLoaded);
				if (!hostPrerequisiteFixed && scenario === "loose during restore") {
					state.reversePath = reversePathFixture(policy, { all: "2" });
				}
				if (!hostPrerequisiteFixed && scenario === "default route missing during restore") {
					state.reversePath = reversePathFixture(policy, { route: "" });
				}
				if (!hostPrerequisiteFixed && scenario === "snapshot enabled during restore") {
					state.persistenceProblem = "An enabled service restores a saved snapshot.";
				}
				if (scenario === "verification fails" && rules.some((rule) => rule.port === 443)) {
					state.filters[4].live.push("-A ufw-user-input -j DROP");
				}
				return evaluateFirewall(state, rules, true);
			},
		};
		writeFileSync(runtime.defaultsPath, "IPV6=yes\nMANAGE_BUILTINS=no\n");
		if (!["unreadable without VPN", "missing config on restore"].includes(scenario)) {
			writeFileSync(runtime.config, JSON.stringify(configured));
		}
		if (
			![
				"first apply",
				"baseline matches",
				"unreadable first pending",
				"unreadable without VPN",
			].includes(scenario)
		) {
			writeFileSync(runtime.confirmed, JSON.stringify({ id: "old", policy: previous }));
		}
		const desired = rulesFor(configured);
		if (foreignRule !== "") {
			const fixture = testFirewallState(desired);
			fixture.filters[4].live.unshift(foreignRule);
			assert.ok(
				evaluateFirewall(fixture, desired).some(
					(problem) => problem.reason === "live_rules" && problem.message.includes("unmanaged"),
				),
			);
			assert.throws(() => apply(configured, desired, runtime), {
				message: `IPv4 built-in rules survive UFW reset. Review and remove the conflicting rules first.\n${foreignRule}`,
			});
			assert.equal(armed, 0);
			assert.deepEqual(calls, []);
			assert.ok(!existsSync(runtime.pending));
			assert.ok(!existsSync(runtime.bootGuard));
			return;
		}
		if (scenario === "baseline matches") {
			apply(configured, desired, runtime);
			assert.deepEqual(readTestChange(runtime.confirmed).policy, configured);
			assert.equal(armed, 0);
			return;
		}
		if (scenario === "timer expires") {
			assert.throws(() => apply(configured, desired, runtime), /timer has expired/u);
			const state = readTestChange(runtime.pending);
			assert.equal(state.started, true);
			assert.equal(state.changedAt, undefined);
			assert.throws(() => confirm(desired, runtime), /no matching firewall change/u);
			restoreUfw(runtime);
			assert.deepEqual(policies.at(-1), wanted(rulesFor(previous)));
			return;
		}
		if (
			[
				"partial apply",
				"stop fails",
				"service unloaded",
				"schedule rejected",
				"late confirm",
			].includes(scenario)
		) {
			let retryId: string | undefined;
			if (scenario === "schedule rejected") {
				assert.throws(() => apply(configured, desired, runtime), /schedule rejected/u);
				restoreUfw(runtime);
				assert.deepEqual(calls, []);
				shouldReject = false;
			}
			if (scenario === "partial apply") {
				assert.throws(() => apply(configured, desired, runtime), /injected partial apply failure/u);
				const interrupted = readTestChange(runtime.pending);
				assert.equal(interrupted.started, true);
				assert.equal(interrupted.changedAt, undefined);
				retryId = interrupted.id;
				assertEmergencyGuards(guards, true);
				assert.equal(bootLoads, 1);
				assert.match(
					readFileSync(runtime.bootGuard, "utf8"),
					/ip saddr 198\.51\.100\.128\/25 tcp dport 22 accept/u,
				);
			}
			apply(configured, desired, runtime);
			assert.equal(armed, 1);
			const applied = readTestChange(runtime.pending);
			assert.equal(applied.changedAt, 100);
			if (retryId !== undefined) {
				assert.equal(applied.id, retryId);
			}
			assert.throws(() => confirm(desired, runtime), /new SSH connection/u);
			sshAge = 110;
			if (scenario === "late confirm") {
				waiting = false;
				assert.throws(() => confirm(desired, runtime), /after the recovery timer expires/u);
				assert.equal(readTestChange(runtime.confirmed).id, "old");
				restoreUfw(runtime);
				assert.deepEqual(policies.at(-1), wanted(rulesFor(previous)));
				return;
			}
			confirm(desired, runtime);
			assert.equal(existsSync(runtime.pending), scenario === "stop fails");
			assert.deepEqual(policies.at(-1), wanted(desired));
			restoreUfw(runtime);
			assert.ok(!existsSync(runtime.pending));
			assert.ok(!existsSync(runtime.bootGuard));
			return;
		}
		armRecovery(change, runtime);
		if (scenario === "unstarted change") {
			writeFileSync(runtime.bootGuard, bootGuardRules(desired.filter(({ port }) => port === 22)));
			bootFilterLoaded = true;
			restoreUfw(runtime);
			assert.deepEqual(calls, []);
			assert.equal(bootFilterLoaded, false);
			assert.ok(!existsSync(runtime.bootGuard));
			assert.ok(!existsSync(runtime.pending));
			return;
		}
		writeFileSync(runtime.pending, JSON.stringify({ ...change, started: true }));
		if (scenario.startsWith("unreadable")) {
			verifyUnreadableRecovery();
			return;
		}
		writeFileSync(runtime.bootGuard, bootGuardRules(desired.filter(({ port }) => port === 22)));
		if (["first apply", "verification fails"].includes(scenario)) {
			assert.throws(() => restoreUfw(runtime), /applied a VPN-only emergency policy/u);
			assert.deepEqual(calls, [
				...(scenario === "verification fails" ? ["reset", "verify"] : []),
				"reset",
				"verify",
			]);
			assert.deepEqual(policies.at(-1), [
				...shared.slice(0, 2),
				...(scenario === "verification fails"
					? ["allow from 198.51.100.128/25 to any port 22 proto tcp"]
					: []),
			]);
			assertEmergencyGuards(guards, scenario === "verification fails");
			assert.equal(bootFilterLoaded, true);
			assert.match(readFileSync(runtime.bootGuard, "utf8"), /tcp dport 22 accept/u);
		} else if (
			[
				"loose during restore",
				"default route missing during restore",
				"snapshot enabled during restore",
			].includes(scenario)
		) {
			assert.throws(
				() => restoreUfw(runtime),
				/Restored the last confirmed UFW policy\. The emergency guard remains active/u,
			);
			assert.deepEqual(calls, ["reset", "verify"]);
			assert.deepEqual(policies, [wanted(rulesFor(previous))]);
			assertEmergencyGuards(guards, true);
			assert.equal(bootFilterLoaded, true);
			assert.ok(existsSync(runtime.pending));
			hostPrerequisiteFixed = true;
			restoreUfw(runtime);
			assert.equal(guards.size, 0);
			assert.equal(bootFilterLoaded, false);
			assert.ok(!existsSync(runtime.bootGuard));
			assert.ok(!existsSync(runtime.pending));
		} else {
			restoreUfw(runtime);
			assert.deepEqual(calls, [
				...(scenario === "backup collision" ? ["wait for backup filename"] : []),
				"reset",
				"verify",
				"verify live",
			]);
			assert.deepEqual(policies[0], wanted(rulesFor(previous)));
			assert.equal(guards.size, 0);
			assert.ok(!existsSync(runtime.pending));
		}
	});
}

const k3sV4 = [
	"-P INPUT DROP",
	"-P FORWARD DROP",
	"-P OUTPUT ACCEPT",
	'-A INPUT -m comment --comment "kube-router input" -j KUBE-ROUTER-INPUT',
	"-A INPUT -j KUBE-FIREWALL",
	'-A INPUT -m comment --comment "KUBE-ROUTER rule to explicitly ACCEPT traffic that comply to network policies" -m mark --mark 0x20000/0x20000 -j ACCEPT',
	"-A INPUT -j ufw-before-logging-input",
	"-A INPUT -j ufw-before-input",
	"-A INPUT -j ufw-after-input",
	"-A INPUT -j ufw-after-logging-input",
	"-A INPUT -j ufw-reject-input",
	"-A INPUT -j ufw-track-input",
	'-A FORWARD -m comment --comment "kube-router forwarding" -j KUBE-ROUTER-FORWARD',
	"-A FORWARD -m conntrack --ctstate NEW -j KUBE-PROXY-FIREWALL",
	"-A FORWARD -j KUBE-FORWARD",
	"-A FORWARD -j KUBE-SERVICES",
	"-A FORWARD -j KUBE-EXTERNAL-SERVICES",
	"-A FORWARD -j FLANNEL-FWD",
	"-A FORWARD -j DOCKER-USER",
	"-A FORWARD -j DOCKER-FORWARD",
	"-A FORWARD -i br-a0b1c2d3e4f5 ! -o br-a0b1c2d3e4f5 -j ACCEPT",
	"-A FORWARD -j ufw-before-forward",
	"-A OUTPUT -j ufw-before-output",
	"-A ufw-before-input -j ufw-not-local",
	"-A ufw-before-input -j ufw-user-input",
	"-A ufw-before-forward -j ufw-user-forward",
	"-A ufw-before-output -j ufw-user-output",
	'-A ufw-logging-deny -m limit --limit 3/min --limit-burst 10 -j LOG --log-prefix "[UFW BLOCK] "',
	"-A ufw-not-local -m addrtype --dst-type LOCAL -j RETURN",
	"-A ufw-not-local -m addrtype --dst-type MULTICAST -j RETURN",
	"-A ufw-not-local -m addrtype --dst-type BROADCAST -j RETURN",
	"-A ufw-not-local -m limit --limit 3/min --limit-burst 10 -j ufw-logging-deny",
	"-A ufw-not-local -j DROP",
	"-A ufw-skip-to-policy-input -j DROP",
	"-A ufw-user-limit -j REJECT --reject-with icmp-port-unreachable",
	"-A ufw-user-limit-accept -j ACCEPT",
	"-A ufw-user-input -s 192.0.2.0/24 -p tcp -m tcp --dport 22 -j ACCEPT",
	"-A ufw-user-input -s 198.51.100.4/32 -p tcp -m tcp --dport 9100 -j ACCEPT",
	"-A ufw-user-input -p tcp -m tcp --dport 80 -j ACCEPT",
	"-A ufw-user-input -p tcp -m tcp --dport 443 -j ACCEPT",
	"-A ufw-user-input -i cni0 -j ACCEPT",
	"-A ufw-user-input -i flannel.1 -j ACCEPT",
];
const k3sV6 = [
	"-P INPUT DROP",
	"-P FORWARD DROP",
	"-P OUTPUT ACCEPT",
	"-A INPUT -i lo -j ACCEPT",
	"-A INPUT -j ufw6-before-logging-input",
	"-A INPUT -j ufw6-before-input",
	"-A INPUT -j ufw6-after-input",
	"-A INPUT -j ufw6-after-logging-input",
	"-A INPUT -j ufw6-reject-input",
	"-A INPUT -j ufw6-track-input",
	"-A FORWARD -j KUBE-FORWARD",
	"-A FORWARD -m conntrack --ctstate NEW -j KUBE-PROXY-FIREWALL",
	"-A FORWARD -j ufw6-before-forward",
	"-A OUTPUT -j ufw6-before-output",
	"-A ufw6-before-input -m rt --rt-type 0 -j DROP",
	"-A ufw6-before-input -j ufw6-user-input",
	"-A ufw6-before-forward -j ufw6-user-forward",
	"-A ufw6-before-output -j ufw6-user-output",
	'-A ufw6-logging-deny -m limit --limit 3/min --limit-burst 10 -j LOG --log-prefix "[UFW BLOCK] "',
	"-A ufw6-skip-to-policy-input -j DROP",
	"-A ufw6-user-limit -j REJECT --reject-with icmp6-port-unreachable",
	"-A ufw6-user-limit-accept -j ACCEPT",
	"-A ufw6-user-input -s 2001:db8:1::/64 -p tcp -m tcp --dport 22 -j ACCEPT",
	"-A ufw6-user-input -s 2001:db8:2::4/128 -p tcp -m tcp --dport 9100 -j ACCEPT",
	"-A ufw6-user-input -p tcp -m tcp --dport 80 -j ACCEPT",
	"-A ufw6-user-input -p tcp -m tcp --dport 443 -j ACCEPT",
	"-A ufw6-user-input -i cni0 -j ACCEPT",
	"-A ufw6-user-input -i flannel.1 -j ACCEPT",
];

void test("the check reports unmanaged input rules and jumps around the UFW user rules", () => {
	const rules = rulesFor(k3sPolicy);
	for (const [family, lines, exception] of [
		[4, k3sV4, "-A INPUT -p tcp -m tcp --dport 6443 -j ACCEPT"],
		[4, k3sV4, "-A INPUT -m mark --mark 0x10000/0x10000 -j ACCEPT"],
		[4, k3sV4, '-A INPUT -m comment --comment "local rules" -j CUSTOM-INPUT'],
		[6, k3sV6, "-A ufw6-before-input -p udp -m udp --dport 8472 -j ACCEPT"],
		[6, k3sV6, "-A ufw6-after-input -p udp -m udp --dport 8472 -j ACCEPT"],
		[4, k3sV4, "-A ufw-before-logging-input -p tcp -m tcp --dport 6443 -j ACCEPT"],
		[4, k3sV4, "-A ufw-reject-input -p tcp -m tcp --dport 6443 -j ACCEPT"],
		[6, k3sV6, "-A ufw6-track-input -p udp -m udp --dport 8472 -j ACCEPT"],
	] as const) {
		assert.deepEqual(liveDrift([...lines, exception], family, rules), [
			`IPv${family} has an unmanaged input rule.`,
		]);
	}
	assert.deepEqual(
		liveDrift(
			[...k3sV4, "-A ufw-before-input -p udp -m udp --sport 67 --dport 68 -j ACCEPT"],
			4,
			rules,
		),
		[],
	);
});

void test("reports altered UFW input helper chains", () => {
	const rules = rulesFor(k3sPolicy);
	for (const [family, lines, rule] of [
		[4, k3sV4, "-A ufw-not-local -p tcp -m tcp --dport 443 -j DROP"],
		[4, k3sV4, "-A ufw-not-local -j ACCEPT"],
		[4, k3sV4, "-A ufw-logging-deny -j DROP"],
		[4, k3sV4, "-A ufw-skip-to-policy-input -j ACCEPT"],
		[4, k3sV4, "-A ufw-user-limit -j ACCEPT"],
		[6, k3sV6, "-A ufw6-user-limit-accept -p tcp -m tcp --dport 443 -j REJECT"],
	] as const) {
		assert.deepEqual(liveDrift([rule, ...lines], family, rules), [
			`IPv${family} has an unmanaged input rule.`,
		]);
	}
	assert.deepEqual(
		liveDrift(
			k3sV4.filter((line) => !line.includes("--dst-type LOCAL -j RETURN")),
			4,
			rules,
		),
		["IPv4 has an unmanaged input rule."],
	);
});

void test("the check reports disabled IPv6 even when the other UFW settings match", () => {
	const expected = [
		"DEFAULT_INPUT_POLICY=DROP",
		"DEFAULT_OUTPUT_POLICY=ACCEPT",
		"DEFAULT_FORWARD_POLICY=DROP",
	].join("\n");
	assert.deepEqual(
		settingsDrift(`IPV6=no\n${expected}`, "ENABLED=yes", "enabled").map(({ reason }) => reason),
		["ipv6_disabled"],
	);
	assert.deepEqual(settingsDrift(`IPV6=yes\n${expected}`, "ENABLED=yes", "enabled"), []);
});

void test("recognizes both live k3s rule sets and checks saved filter rules per family", () => {
	const rules = rulesFor(k3sPolicy);
	const saved = [
		"-A ufw-user-input -p tcp --dport 22 -s 192.0.2.0/24 -j ACCEPT",
		"-A ufw-user-input -p tcp --dport 9100 -s 198.51.100.4 -j ACCEPT",
		"-A ufw-user-input -p tcp --dport 80 -j ACCEPT",
		"-A ufw-user-input -p tcp --dport 443 -j ACCEPT",
		"-A ufw-user-input -i cni0 -j ACCEPT",
		"-A ufw-user-input -i flannel.1 -j ACCEPT",
	];
	assert.equal(savedDrift(["# UFW metadata", ...saved.toReversed()].join("\n"), 4, rules), false);
	assert.equal(savedDrift(saved.slice(1).join("\n"), 4, rules), true);
	assert.deepEqual(liveDrift(k3sV4, 4, rules), []);
	assert.deepEqual(liveDrift(k3sV6, 6, rules), []);
	assert.deepEqual(blockedByBuiltInRules(k3sV4, 4, rules), []);
	assert.deepEqual(blockedByBuiltInRules(k3sV6, 6, rules), []);
	const earlyDeny = "-A INPUT -p tcp -m tcp --dport 443 -j DROP";
	assert.deepEqual(blockedByBuiltInRules([earlyDeny, ...k3sV4], 4, rules), [earlyDeny]);
	for (const network of ["10.42.0.0/16", "10.43.0.0/16"]) {
		const unscoped = `-A ufw-user-input -s ${network} -j ACCEPT`;
		assert.deepEqual(liveDrift([...k3sV4, unscoped], 4, rules), [
			"IPv4 live UFW input rules differ.",
		]);
		assert.equal(savedDrift([...saved, unscoped].join("\n"), 4, rules), true);
	}
});

void test("requires effective strict reverse-path filtering for the public interface", () => {
	assert.equal(
		publicInterface({ publicInterface: "eth0" }, () => "default dev eth0"),
		"eth0",
	);
	assert.equal(
		publicInterface({}, () => "default via 192.0.2.1 dev eth0 proto static"),
		"eth0",
	);
	assert.throws(() => publicInterface({}, () => "default dev eth0\ndefault dev eth1"));
	assert.throws(() => publicInterface({ publicInterface: "../all" }, () => "default dev eth0"));
	assert.throws(() => publicInterface({ publicInterface: "cni0" }, () => "default dev cni0"));
	assert.deepEqual(reversePathFixture({ publicInterface: "eth1" }), [
		{
			reason: "reverse_path_filter",
			message:
				"Could not verify IPv4 reverse-path filtering. Set publicInterface to eth0, the IPv4 default-route interface.",
		},
	]);

	for (const [all, device] of [
		["2", "1"],
		["0", "2"],
		["0", "0"],
		["1", "2"],
	] as const) {
		assert.deepEqual(
			reversePathFixture({}, { all, device }).map(({ reason }) => reason),
			["reverse_path_filter"],
		);
	}
	assert.deepEqual(reversePathFixture({}, { all: "0\n", device: "1\n" }), []);
	assert.deepEqual(reversePathFixture({}, { all: "1" }), []);
});

void test("requires a persisted strict reverse-path declaration for the routed interface", () => {
	for (const persisted of [
		null,
		"",
		"net/ipv4/conf/eth0/rp_filter = 1",
		strictSysctl.replace("eth0", "eth1"),
		`${strictSysctl}net.ipv4.conf.eth0.rp_filter = 2\n`,
	]) {
		const state = testFirewallState([]);
		state.reversePath = reversePathFixture({}, { persisted });
		assert.deepEqual(
			evaluateFirewall(state, []).map(({ reason }) => reason),
			["reverse_path_filter"],
		);
	}
	assert.deepEqual(reversePathFixture({}, { persisted: strictSysctl.replaceAll("/", ".") }), []);
});

void test("reads reverse-path settings for a dotted interface", () => {
	for (const key of ["net/ipv4/conf/eth0.100/rp_filter", "net.ipv4.conf.eth0/100.rp_filter"]) {
		const files = new Map([
			["/proc/sys/net/ipv4/conf/all/rp_filter", "0"],
			["/proc/sys/net/ipv4/conf/eth0.100/rp_filter", "1"],
			[reversePathFile, `net/ipv4/conf/all/rp_filter = 0\n${key} = 1\n`],
		]);
		assert.deepEqual(
			reversePathDrift(
				{ publicInterface: "eth0.100" },
				() => "default dev eth0.100",
				(file) => {
					const value = files.get(file);
					assert.ok(value !== undefined);
					return value;
				},
			),
			[],
		);
	}
});

void test("a loaded boot guard reports drift even when UFW matches the policy", () => {
	const rules = rulesFor(k3sPolicy);
	const state = testFirewallState(rules, true);
	const problems = evaluateFirewall(state, rules);
	assert.deepEqual(
		problems.map(({ reason }) => reason),
		["recovery_guard"],
	);
	assert.match(
		renderPolicyMetrics(
			problems.map(({ reason }) => reason),
			1,
		),
		/^host_firewall_policy_ok 0$/mu,
	);
	assert.deepEqual(evaluateFirewall(state, rules, true), []);
	assert.deepEqual(evaluateFirewall({ ...state, bootGuardActive: false }, rules), []);
});

void test("reports denies before required input rules and allows stock invalid-packet drops", () => {
	const rules = rulesFor(k3sPolicy);
	const builtin = "-A INPUT -p tcp -m tcp --dport 443 -j DROP";
	const before = "-A ufw6-before-input -p tcp -m tcp --dport 22 -j REJECT";
	for (const deny of [builtin, before]) {
		assert.deepEqual(liveDrift([deny, ...k3sV6], 6, rules), [
			"IPv6 has an input deny before the required UFW rules.",
		]);
		assert.deepEqual(liveDrift([...k3sV6, deny], 6, rules), []);
	}
	assert.deepEqual(
		liveDrift(["-A ufw6-before-input -m conntrack --ctstate INVALID -j DROP", ...k3sV6], 6, rules),
		[],
	);
	for (const family of [4, 6] as const) {
		const lines = family === 4 ? k3sV4 : k3sV6;
		const chain = family === 4 ? "ufw-before-logging-input" : "ufw6-before-logging-input";
		assert.deepEqual(
			liveDrift([...lines, `-A ${chain} -p tcp -m tcp --dport 443 -j DROP`], family, rules),
			[`IPv${family} has an input deny before the required UFW rules.`],
		);
		assert.deepEqual(liveDrift([...lines, `-A ${chain} -j RETURN`], family, rules), []);
	}
});

void test("preserves scoped ingress denies for private platform ports", () => {
	const rules = rulesFor(k3sPolicy);
	const denies = [
		'-A INPUT -i eth0 -p udp -m udp --dport 8472 -m comment --comment "protect overlay" -j DROP',
		"-A INPUT -i eth0 -p tcp -m multiport --dports 6443,10250 -j DROP",
	];
	assert.deepEqual(liveDrift([...denies, ...k3sV4], 4, rules), []);
	assert.deepEqual(liveDrift([...denies, ...k3sV6], 6, rules), []);
	for (const conflicting of [
		"-A INPUT -i eth0 -p tcp -m multiport --dports 6443,443 -j DROP",
		"-A INPUT -i eth0 -p tcp -m tcp --dport 9100 -j REJECT",
		"-A INPUT -i cni0 -p tcp -m tcp --dport 6443 -j DROP",
		"-A INPUT -i flannel.1 -p udp -m udp --dport 8472 -j DROP",
	]) {
		assert.deepEqual(liveDrift([conflicting, ...k3sV4], 4, rules), [
			"IPv4 has an input deny before the required UFW rules.",
		]);
	}
});

void test("detects changed defaults, missing live hooks, and extra live rules", () => {
	const rules = rulesFor(k3sPolicy);
	const changed = k3sV6.filter(
		(line) =>
			!line.includes("-P INPUT") &&
			!line.includes("before-forward -j") &&
			!line.includes("-i cni0"),
	);
	assert.deepEqual(
		liveDrift(
			[
				...changed,
				"-P INPUT ACCEPT",
				"-A ufw6-user-output -j DROP",
				"-A ufw6-user-forward -j ACCEPT",
			],
			6,
			rules,
		),
		[
			"IPv6 UFW INPUT chain or policy differs.",
			"IPv6 UFW OUTPUT has extra rules.",
			"IPv6 UFW FORWARD chain or policy differs.",
			"IPv6 UFW FORWARD has extra rules.",
			"IPv6 live UFW input rules differ.",
		],
	);
});

void test("an enabled persistence service cannot share ownership with UFW", () => {
	assert.equal(conflictingSnapshot("enabled", true, false), true);
	assert.equal(conflictingSnapshot("enabled-runtime", false, true), true);
	assert.equal(conflictingSnapshot("enabled", false, false), false);
	assert.equal(conflictingSnapshot("disabled", true, true), false);
	assert.equal(conflictingSnapshot("", false, false), false);
});

void test("reports the verdict, a bounded set of drift reasons, and the check time", () => {
	const metrics = renderPolicyMetrics(["live_rules", "netfilter_persistent", "live_rules"], 123);
	assert.match(metrics, /^host_firewall_policy_ok 0$/mu);
	assert.match(metrics, /^host_firewall_policy_check_timestamp_seconds 123$/mu);
	assert.deepEqual(
		metrics.split("\n").filter((line) => line.startsWith("host_firewall_policy_drift{")),
		[
			'host_firewall_policy_drift{reason="live_rules"} 1',
			'host_firewall_policy_drift{reason="netfilter_persistent"} 1',
		],
	);
	assert.match(renderPolicyMetrics([], 124), /^host_firewall_policy_ok 1$/mu);
	assert.doesNotMatch(renderPolicyMetrics([], 124), /^host_firewall_policy_drift\{/mu);
});

const dualStack = {
	...k3sPolicy,
	podCidrs: ["10.42.0.0/16", "fd00:10:42::/56"],
	serviceCidrs: ["10.43.0.0/16", "fd00:10:43::/112"],
};

void test("the sandbox ICMP table drops echo requests from each Pod network to outside the cluster", () => {
	assert.equal(
		sandboxIcmpTable(dualStack),
		[
			"table inet hephaestus_sandbox_icmp {",
			"\tchain prerouting {",
			"\t\ttype filter hook prerouting priority raw; policy accept;",
			"\t\tip saddr 10.42.0.0/16 ip daddr != 10.42.0.0/16 ip daddr != 10.43.0.0/16 icmp type echo-request drop",
			"\t\tip6 saddr fd00:10:42::/56 ip6 daddr != fd00:10:42::/56 ip6 daddr != fd00:10:43::/112 icmpv6 type echo-request drop",
			"\t}",
			"}",
			"",
		].join("\n"),
	);
	assert.match(
		sandboxIcmpScript(sandboxIcmpTable(k3sPolicy) ?? ""),
		/^add table inet hephaestus_sandbox_icmp\ndelete table inet hephaestus_sandbox_icmp\ntable inet /u,
	);
	assert.equal(sandboxIcmpTable({ ...base, k3s: false, http3: false }), null);
});

/** The confirmed k3s policy that the previous release recorded: it has no Pod or Service networks. */
const { podCidrs: _legacyPods, serviceCidrs: _legacyServices, ...legacy } = dualStack;

void test("rejects a bad, too wide or misplaced Pod or Service network", () => {
	for (const invalid of [
		{ podCidrs: ["10.42.0.1/16"] },
		{ podCidrs: ["0.0.0.0/0"] },
		{ podCidrs: [] },
		{ podCidrs: "10.42.0.0/16" },
		{ podCidrs: ["10.42.0.0/16", "10.42.0.0/16"] },
		{ serviceCidrs: ["10.43.0.0"] },
		{ serviceCidrs: ["<service-range>"] },
		{ serviceCidrs: ["fd00:10:43::/129"] },
		{ podCidrs: undefined },
		// Wider than an IPv4 /8 or an IPv6 /32.
		{ podCidrs: ["10.0.0.0/7"] },
		{ serviceCidrs: ["0.0.0.0/1"] },
		{ podCidrs: ["10.42.0.0/16", "fd00::/31"], serviceCidrs: ["10.43.0.0/16", "fd00:10:43::/112"] },
		// Pod and Service networks of different IP families, in both directions.
		{ serviceCidrs: ["10.43.0.0/16", "fd00:10:43::/112"] },
		{ podCidrs: ["10.42.0.0/16", "fd00:10:42::/56"] },
	]) {
		const config = { ...k3sPolicy, ...invalid };
		assert.throws(() => rulesFor(config));
		assert.throws(() => sandboxIcmpTable(config));
		assert.deepEqual(
			sandboxIcmpDrift(config, {
				live: () => null,
				saved: () => null,
				unit: unitOf(),
			}).map(({ reason, message }) => [reason, message.startsWith("Could not verify")]),
			[["sandbox_icmp", true]],
		);
	}
	assert.throws(
		() => rulesFor({ ...k3sPolicy, serviceCidrs: ["10.43.0.0/16", "fd00:10:43::/112"] }),
		/same IP families/u,
	);
	assert.throws(() => rulesFor({ ...k3sPolicy, podCidrs: ["10.0.0.0/7"] }), /no wider than/u);
	assert.doesNotThrow(() => rulesFor({ ...k3sPolicy, podCidrs: ["10.0.0.0/8"] }));
	const { podCidrs: _pods, ...withoutPods } = k3sPolicy;
	assert.throws(() => rulesFor(withoutPods), /Declare both podCidrs and serviceCidrs/u);
	assert.throws(
		() => rulesFor({ ...base, k3s: false, http3: false, podCidrs: ["10.42.0.0/16"] }),
		/only on a k3s host/u,
	);
});

void test("a policy of the previous release has no sandbox ICMP table, and --check and --apply refuse it", () => {
	assert.deepEqual(rulesFor(legacy), rulesFor(dualStack));
	assert.equal(sandboxIcmpTable(legacy), null);
	assert.deepEqual(
		declarationDrift(legacy).map(({ reason, message }) => [reason, message]),
		[["sandbox_icmp", "Declare podCidrs and serviceCidrs in the policy of this k3s host."]],
	);
	assert.deepEqual(declarationDrift(dualStack), []);
	assert.deepEqual(declarationDrift({ ...base, k3s: false, http3: false }), []);
});

const loadedCommand =
	"{ path=/usr/sbin/nft ; argv[]=/usr/sbin/nft --file /etc/hephaestus/host-firewall-sandbox-icmp.nft ; ignore_errors=no ; start_time=[Thu 2026-12-03 10:00:00 UTC] ; stop_time=[Thu 2026-12-03 10:00:00 UTC] ; pid=812 ; code=exited ; status=0 }";
const releaseUnit = path.join(
	import.meta.dirname,
	"../deploy/host-firewall/hephaestus-sandbox-icmp.service",
);
const loadedUnit: Record<string, string> = {
	UnitFileState: "enabled",
	ActiveState: "active",
	Result: "success",
	ExecStart: loadedCommand,
	DropInPaths: "",
	FragmentPath: releaseUnit,
	NeedDaemonReload: "no",
};

void test("the script carries the release's boot unit byte for byte", () => {
	assert.equal(sandboxIcmpUnitText, readFileSync(releaseUnit, "utf8"));
});

void test("a boot unit whose file differs from the release's is drift, though its command matches", (t) => {
	const directory = mkdtempSync(path.join(tmpdir(), "sandbox-icmp-unit-"));
	t.after(() => rmSync(directory, { recursive: true, force: true }));
	const edited = path.join(directory, "hephaestus-sandbox-icmp.service");
	writeFileSync(
		edited,
		sandboxIcmpUnitText.replace(
			"ConditionPathExists=/etc/hephaestus/host-firewall-sandbox-icmp.nft",
			"ConditionPathExists=/nonexistent",
		),
	);
	const table = sandboxIcmpTable(k3sPolicy) ?? "";
	const host = { live: () => table, saved: () => sandboxIcmpScript(table), unit: unitOf() };
	assert.deepEqual(sandboxIcmpDrift(k3sPolicy, host), []);
	// The file on disk is the release's, but systemd still runs a unit that it loaded before.
	const stale: Record<string, string>[] = [
		{ NeedDaemonReload: "yes" },
		{ ExecStop: "{ path=/usr/sbin/nft ; argv[]=/usr/sbin/nft flush ruleset ; }" },
		{ ExecStartPre: "{ path=/bin/true ; argv[]=/bin/true ; }" },
	];
	for (const loaded of stale) {
		assert.deepEqual(
			sandboxIcmpDrift(k3sPolicy, { ...host, unit: unitOf(loaded) }).map(({ reason }) => reason),
			["sandbox_icmp"],
			JSON.stringify(loaded),
		);
	}
	for (const fragment of [edited, path.join(directory, "missing.service"), ""]) {
		assert.deepEqual(
			sandboxIcmpDrift(k3sPolicy, { ...host, unit: unitOf({ FragmentPath: fragment }) }).map(
				({ reason }) => reason,
			),
			["sandbox_icmp"],
			fragment,
		);
	}
});

function unitOf(changes: Record<string, string> = {}) {
	return (property: string) => ({ ...loadedUnit, ...changes })[property] ?? "";
}

void test("the check reports a missing, changed or unsaved table, and a boot unit that did not load it", () => {
	const table = sandboxIcmpTable(k3sPolicy) ?? "";
	// nft lists with tabs; the comparison ignores indentation.
	const listed = table.replaceAll("\t", "    ");
	const host = { live: () => listed, saved: () => sandboxIcmpScript(table), unit: unitOf() };
	assert.deepEqual(sandboxIcmpDrift(k3sPolicy, host), []);
	// Only boot starts the unit: a host that has not restarted since its install passes while its table holds.
	assert.deepEqual(
		sandboxIcmpDrift(k3sPolicy, { ...host, unit: unitOf({ ActiveState: "inactive" }) }),
		[],
	);
	const changed = table.replace("ip daddr != 10.43.0.0/16 ", "");
	for (const [drifted, message] of [
		[{ live: () => null }, /live sandbox ICMP table differs/u],
		[{ live: () => changed }, /live sandbox ICMP table differs/u],
		[{ saved: () => null }, /saved sandbox ICMP table/u],
		[{ saved: () => sandboxIcmpScript(changed) }, /saved sandbox ICMP table/u],
		[{ unit: unitOf({ UnitFileState: "disabled" }) }, /is not enabled/u],
		[{ unit: unitOf({ ActiveState: "failed", Result: "exit-code" }) }, /failed to load/u],
		[{ unit: unitOf({ ActiveState: "activating" }) }, /failed to load/u],
		[
			{
				unit: unitOf({
					DropInPaths: "/etc/systemd/system/hephaestus-sandbox-icmp.service.d/override.conf",
				}),
			},
			/has a drop-in/u,
		],
		[
			{ unit: unitOf({ ExecStart: "{ path=/bin/true ; argv[]=/bin/true ; ignore_errors=no }" }) },
			/differs from the unit of the release/u,
		],
		[
			{
				unit: unitOf({
					ExecStart: `${loadedCommand} { path=/usr/sbin/nft ; argv[]=/usr/sbin/nft flush ruleset ; }`,
				}),
			},
			/differs from the unit of the release/u,
		],
	] as const) {
		const problems = sandboxIcmpDrift(k3sPolicy, { ...host, ...drifted });
		assert.deepEqual(
			problems.map(({ reason }) => reason),
			["sandbox_icmp"],
		);
		assert.match(problems.map(({ message: text }) => text).join("\n"), message);
	}
	const plain = { ...base, k3s: false, http3: false };
	for (const policy of [plain, legacy]) {
		assert.deepEqual(
			sandboxIcmpDrift(policy, { ...host, live: () => null, saved: () => null }),
			[],
		);
		assert.deepEqual(
			sandboxIcmpDrift(policy, host).map(({ reason }) => reason),
			["sandbox_icmp"],
		);
	}
	const state = testFirewallState(rulesFor(k3sPolicy));
	state.sandboxIcmp = sandboxIcmpDrift(k3sPolicy, { ...host, live: () => null });
	const reasons = evaluateFirewall(state, rulesFor(k3sPolicy)).map(({ reason }) => reason);
	assert.deepEqual(reasons, ["sandbox_icmp"]);
	assert.match(
		renderPolicyMetrics(reasons, 1),
		/^host_firewall_policy_drift\{reason="sandbox_icmp"\} 1$/mu,
	);
});

/**
 * A host for apply and recovery: UFW holds the rules of its last rebuild, nft holds the last table that
 * it loaded, and drift compares both with the policy. Nothing here starts the boot unit.
 */
function icmpHost(directory: string, ufw: string[]) {
	const guardLines =
		"-P INPUT DROP\n-P FORWARD DROP\n-A INPUT -j HEPHAESTUS-RECOVERY\n-A FORWARD -j HEPHAESTUS-RECOVERY-FORWARD";
	const guards = new Set<string>();
	const host = {
		ufw,
		live: null as string | null,
		unitEnabled: true,
		unitChanges: {} as Record<string, string>,
		nftFails: false,
		waiting: false,
		sshAge: 90,
		mutations: [] as string[],
	};
	const saved = () =>
		existsSync(runtime.sandboxIcmp) ? readFileSync(runtime.sandboxIcmp, "utf8") : null;
	const loadTable = (script: string) => {
		const lines = script.split("\n");
		const start = lines.findIndex((line) => line.startsWith("table inet "));
		host.live = start === -1 ? null : lines.slice(start).join("\n");
	};
	const sandboxIcmpAction = (args: string[], input: string | undefined) => {
		if (args[1] !== "-" || input?.includes("hephaestus_sandbox_icmp") !== true) {
			return;
		}
		if (host.nftFails) {
			throw new Error("Could not complete /usr/sbin/nft --file.");
		}
		loadTable(input);
	};
	const unit = (property: string) =>
		unitOf({
			UnitFileState: host.unitEnabled ? "enabled" : "disabled",
			ActiveState: "inactive",
			...host.unitChanges,
		})(property);
	const runtime = {
		directory: path.join(directory, "recovery"),
		pending: path.join(directory, "pending.json"),
		confirmed: path.join(directory, "confirmed.json"),
		config: path.join(directory, "config.json"),
		bootGuard: path.join(directory, "boot.nft"),
		sandboxIcmp: path.join(directory, "sandbox-icmp.nft"),
		defaultsPath: path.join(directory, "defaults"),
		snapshotDrift: () => null,
		reversePathDrift: () => [],
		uptime: () => 100,
		sshConnection: () => host.sshAge,
		unitState(name: string, property: string) {
			if (property === "SubState") {
				return host.waiting ? "waiting" : "dead";
			}
			if (name === "hephaestus-sandbox-icmp.service") {
				return unit(property);
			}
			return property === "UnitFileState" ? "enabled" : "inactive";
		},
		execute(command: string, args: string[], input?: string) {
			if (args.includes("-S")) {
				return guards.has(command) ? guardLines : "";
			}
			host.mutations.push(`${command} ${args.join(" ")}`);
			if (command === "/usr/bin/systemd-run") {
				host.waiting = true;
			} else if (command.endsWith("-restore")) {
				guards.add(command.slice(0, -"-restore".length));
			} else if (args.includes("-X") && args.at(-1) === "HEPHAESTUS-RECOVERY-FORWARD") {
				guards.delete(command);
			} else if (command === "/usr/sbin/ufw" && args.includes("reset")) {
				host.ufw = [];
			} else if (command === "/usr/sbin/ufw" && args[0] === "allow") {
				host.ufw.push(args.join(" "));
			} else if (args[0] === "stop" && args.at(-1)?.endsWith(".timer") === true) {
				host.waiting = false;
			} else {
				sandboxIcmpAction(args, input);
			}
			return "";
		},
		drift(rules: ReturnType<typeof rulesFor>, guarded?: boolean, policy?: unknown) {
			const state = testFirewallState(rules);
			state.sandboxIcmp = sandboxIcmpDrift(policy, { live: () => host.live, saved, unit });
			if (JSON.stringify(host.ufw) !== JSON.stringify(wanted(rules))) {
				state.filters[4].live.push("-A ufw-user-input -j DROP");
			}
			return evaluateFirewall(state, rules, guarded);
		},
	};
	writeFileSync(runtime.defaultsPath, "IPV6=yes\nMANAGE_BUILTINS=no\n");
	writeFileSync(runtime.config, JSON.stringify(dualStack));
	const applyAndConfirm = (policy: unknown) => {
		apply(policy, rulesFor(policy), runtime);
		host.sshAge = 110;
		confirm(rulesFor(policy), runtime, policy);
		host.sshAge = 90;
	};
	return { host, runtime, applyAndConfirm };
}

const fullChange = (mutations: string[]) =>
	mutations.some((line) => line.startsWith("/usr/bin/systemd-run")) &&
	mutations.some((line) => line.endsWith("ufw --force reset"));

void test("apply installs and saves the sandbox ICMP table, a reapply changes nothing, and recovery restores it", (t) => {
	const directory = mkdtempSync(path.join(tmpdir(), "host-firewall-icmp-"));
	t.after(() => rmSync(directory, { recursive: true, force: true }));
	const { host, runtime, applyAndConfirm } = icmpHost(directory, []);
	const table = sandboxIcmpTable(dualStack);

	host.unitEnabled = false;
	assert.throws(
		() => apply(dualStack, rulesFor(dualStack), runtime),
		/Enable hephaestus-sandbox-icmp\.service/u,
	);
	assert.equal(host.mutations.length, 0);
	host.unitEnabled = true;

	applyAndConfirm(dualStack);
	assert.ok(fullChange(host.mutations));
	// The rebuild loads the rendered table through nft and never starts the boot unit.
	assert.ok(host.mutations.includes("/usr/sbin/nft --file -"));
	assert.ok(!host.mutations.some((line) => line.includes("hephaestus-sandbox-icmp.service")));
	assert.equal(host.live, table);
	assert.equal(readFileSync(runtime.sandboxIcmp, "utf8"), sandboxIcmpScript(table ?? ""));
	assert.deepEqual(readTestChange(runtime.confirmed).policy, dualStack);

	host.mutations.length = 0;
	apply(dualStack, rulesFor(dualStack), runtime);
	assert.deepEqual(host.mutations, []);

	// The table alone is gone: apply loads it through the boot unit, with no UFW reset and no timer.
	host.live = null;
	apply(dualStack, rulesFor(dualStack), runtime);
	assert.deepEqual(host.mutations, ["/usr/sbin/nft --file -"]);
	assert.equal(host.live, table);
	assert.ok(!existsSync(runtime.pending));

	// An unconfirmed full change: recovery restores the confirmed table and its file.
	const moved = {
		...dualStack,
		http3: true,
		podCidrs: ["10.52.0.0/16"],
		serviceCidrs: ["10.53.0.0/16"],
	};
	apply(moved, rulesFor(moved), runtime);
	assert.equal(host.live, sandboxIcmpTable(moved));
	host.waiting = false;
	restoreUfw(runtime);
	assert.equal(host.live, table);
	assert.equal(readFileSync(runtime.sandboxIcmp, "utf8"), sandboxIcmpScript(table ?? ""));
	assert.deepEqual(host.ufw, wanted(rulesFor(dualStack)));
	assert.ok(!existsSync(runtime.pending));

	// A host without k3s keeps neither the table nor its file.
	applyAndConfirm({ ...base, k3s: false, http3: false });
	assert.equal(host.live, null);
	assert.ok(!existsSync(runtime.sandboxIcmp));
});

void test("the first apply after the upgrade only loads the table when UFW matches the confirmed policy", (t) => {
	const directory = mkdtempSync(path.join(tmpdir(), "host-firewall-icmp-"));
	t.after(() => rmSync(directory, { recursive: true, force: true }));
	const { host, runtime } = icmpHost(directory, wanted(rulesFor(legacy)));
	writeFileSync(runtime.confirmed, JSON.stringify({ id: "before-upgrade", policy: legacy }));
	assert.throws(() => apply(legacy, rulesFor(legacy), runtime), /Declare podCidrs/u);
	assert.deepEqual(host.mutations, []);

	apply(dualStack, rulesFor(dualStack), runtime);
	assert.ok(!fullChange(host.mutations));
	assert.equal(host.live, sandboxIcmpTable(dualStack));
	assert.deepEqual(readTestChange(runtime.confirmed).policy, dualStack);
	assert.ok(!existsSync(runtime.pending));
	// No change waits for confirmation, so the timer has nothing to restore.
	host.mutations.length = 0;
	restoreUfw(runtime);
	assert.deepEqual(host.mutations, []);
});

void test("timer expiry after a full change restores a confirmed policy of the previous release, without the table", (t) => {
	const directory = mkdtempSync(path.join(tmpdir(), "host-firewall-icmp-"));
	t.after(() => rmSync(directory, { recursive: true, force: true }));
	const { host, runtime } = icmpHost(directory, wanted(rulesFor(legacy)));
	writeFileSync(runtime.confirmed, JSON.stringify({ id: "before-upgrade", policy: legacy }));
	const changed = { ...dualStack, http3: true };

	apply(changed, rulesFor(changed), runtime);
	assert.ok(fullChange(host.mutations));
	assert.equal(host.live, sandboxIcmpTable(changed));
	assert.equal(readTestChange(runtime.pending).started, true);

	// The operator does not confirm. The timer rebuilds the confirmed policy, not the VPN-only one.
	host.waiting = false;
	restoreUfw(runtime);
	assert.deepEqual(host.ufw, wanted(rulesFor(legacy)));
	assert.ok(host.ufw.includes("allow 443/tcp"));
	assert.ok(host.ufw.includes("allow in on cni0"));
	assert.equal(host.live, null);
	assert.ok(!existsSync(runtime.sandboxIcmp));
	assert.ok(!existsSync(runtime.pending));
	assert.deepEqual(readTestChange(runtime.confirmed), {
		id: "before-upgrade",
		started: undefined,
		changedAt: undefined,
		policy: legacy,
	});
});

void test("apply refuses a changed boot unit before it changes UFW or nft", (t) => {
	const directory = mkdtempSync(path.join(tmpdir(), "host-firewall-icmp-"));
	t.after(() => rmSync(directory, { recursive: true, force: true }));
	for (const [changes, ufw] of [
		// The table alone differs, so apply would take the path without UFW reset or timer.
		[{ DropInPaths: "/etc/systemd/system/hephaestus-sandbox-icmp.service.d/override.conf" }, true],
		[{ ExecStart: "{ path=/bin/sh ; argv[]=/bin/sh -c true ; ignore_errors=no }" }, true],
		// UFW differs too, so apply would arm the timer and reset UFW.
		[{ DropInPaths: "/run/systemd/system/hephaestus-sandbox-icmp.service.d/50-start.conf" }, false],
	] as const) {
		const { host, runtime } = icmpHost(directory, ufw ? wanted(rulesFor(dualStack)) : []);
		host.unitChanges = changes;
		assert.throws(
			() => apply(dualStack, rulesFor(dualStack), runtime),
			/differs from the unit of the release or has a drop-in\.\nInstall the unit of the release/u,
		);
		assert.deepEqual(host.mutations, []);
		assert.equal(host.live, null);
	}
});

void test("a table that does not load leaves the restored UFW policy in place and reports sandbox_icmp", (t) => {
	const directory = mkdtempSync(path.join(tmpdir(), "host-firewall-icmp-"));
	t.after(() => rmSync(directory, { recursive: true, force: true }));
	const { host, runtime, applyAndConfirm } = icmpHost(directory, []);
	applyAndConfirm(dualStack);

	// The table is gone and nft cannot load it. A change to UFW still applies.
	host.live = null;
	host.nftFails = true;
	const changed = { ...dualStack, http3: true };
	apply(changed, rulesFor(changed), runtime);
	assert.deepEqual(host.ufw, wanted(rulesFor(changed)));

	// The operator does not confirm. The timer restores the confirmed web and k3s rules, not the VPN-only ones.
	host.waiting = false;
	host.mutations.length = 0;
	restoreUfw(runtime);
	assert.deepEqual(host.ufw, wanted(rulesFor(dualStack)));
	assert.ok(host.ufw.includes("allow 443/tcp"));
	assert.ok(host.ufw.includes("allow in on flannel.1"));
	assert.ok(!existsSync(runtime.bootGuard));
	assert.ok(!existsSync(runtime.pending));
	// No emergency guard remains in either IP family.
	for (const command of ["/usr/sbin/iptables", "/usr/sbin/ip6tables"]) {
		assert.equal(runtime.execute(command, ["-w", "5", "-S"]), "");
	}
	assert.deepEqual(readTestChange(runtime.confirmed).policy, dualStack);
	// The table failure stays visible to the check and its metric.
	assert.deepEqual(
		runtime.drift(rulesFor(dualStack), false, dualStack).map(({ reason }) => reason),
		["sandbox_icmp"],
	);
});
