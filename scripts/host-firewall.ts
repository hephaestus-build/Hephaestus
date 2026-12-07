import { execFileSync, spawnSync } from "node:child_process";
import { randomUUID } from "node:crypto";
import {
	chmodSync,
	chownSync,
	closeSync,
	copyFileSync,
	existsSync,
	fsyncSync,
	mkdirSync,
	openSync,
	readFileSync,
	renameSync,
	rmSync,
	statSync,
	writeFileSync,
} from "node:fs";
import { BlockList, isIP } from "node:net";
import nodePath from "node:path";
import { parseArgs } from "node:util";

type Family = 4 | 6;
interface Rule {
	family?: Family;
	source?: string;
	port?: number;
	protocol?: "tcp" | "udp";
	device?: string;
}

type DriftReason =
	| "netfilter_persistent"
	| "reverse_path_filter"
	| "ipv6_disabled"
	| "boot_disabled"
	| "default_policy"
	| "saved_rules"
	| "live_rules"
	| "recovery_guard"
	| "sandbox_icmp"
	| "check_error";

interface Problem {
	reason: DriftReason;
	message: string;
}

const families = [4, 6] as const;
const defaults = [
	{ chain: "INPUT", direction: "incoming", ufw: "deny", policy: "DROP" },
	{ chain: "OUTPUT", direction: "outgoing", ufw: "allow", policy: "ACCEPT" },
	{ chain: "FORWARD", direction: "routed", ufw: "deny", policy: "DROP" },
] as const;
const lock = "/run/hephaestus-host-firewall.lock";
const pending = "/etc/hephaestus/host-firewall-pending.json";
const confirmed = "/etc/hephaestus/host-firewall-confirmed.json";
const fallbackConfig = "/etc/hephaestus/host-firewall.json";
const bootGuard = "/etc/hephaestus/host-firewall-recovery.nft";
const bootGuardUnit = "hephaestus-firewall-recovery-boot.service";
const guardTable = "hephaestus_firewall_recovery";
const rollback = "hephaestus-host-firewall-rollback";
const recoveryDirectory = "/run/hephaestus-host-firewall-recovery";
const recoveryChain = "HEPHAESTUS-RECOVERY";
const sandboxIcmpFile = "/etc/hephaestus/host-firewall-sandbox-icmp.nft";
const sandboxIcmpUnit = "hephaestus-sandbox-icmp.service";
const sandboxIcmpName = "hephaestus_sandbox_icmp";
const inputHooks = [
	"before-logging",
	"before",
	"after",
	"after-logging",
	"reject",
	"track",
] as const;
const logOnlyChains = [
	"before-logging-input",
	"after-logging-input",
	"reject-input",
	"track-input",
	"logging-allow",
	"logging-deny",
] as const;
const ufw = "/usr/sbin/ufw";
const nft = "/usr/sbin/nft";
const systemctl = "/usr/bin/systemctl";
const reversePathFile = "/etc/sysctl.d/99-hephaestus-public-rp-filter.conf";
const ufwDefaults = "/etc/default/ufw";
const ufwFiles = {
	"user.rules": "/etc/ufw/user.rules",
	"user6.rules": "/etc/ufw/user6.rules",
	"ufw.conf": "/etc/ufw/ufw.conf",
};

function addressFamily(address: string, field: string): Family {
	const family = isIP(address);
	if (
		(family !== 4 && family !== 6) ||
		address.includes("%") ||
		address.toLowerCase().startsWith("::ffff:")
	) {
		throw new Error(`Invalid IP address in ${field}.`);
	}
	return family;
}

function canonicalIpv6(address: string) {
	return new URL(`http://[${address}]/`).hostname.slice(1, -1);
}

function networkAddress(address: string, family: Family, length: number) {
	let words = address.split(".");
	if (family === 6) {
		const [head, tail] = address.split("::");
		const left = head?.split(":").filter(Boolean) ?? [];
		const right = tail?.split(":").filter(Boolean) ?? [];
		const zeroes = Array.from({ length: 8 - left.length - right.length }, () => "0");
		words = [...left, ...zeroes, ...right];
	}
	const width = family === 4 ? 8 : 16;
	const radix = family === 4 ? 10 : 16;
	const masked = words.map((part, index) => {
		const hostBits = Math.min(width, Math.max(0, (index + 1) * width - length));
		const size = 2 ** hostBits;
		return (Math.floor(Number.parseInt(part, radix) / size) * size).toString(radix);
	});
	return family === 4 ? masked.join(".") : canonicalIpv6(masked.join(":"));
}

function sources(values: unknown, field: string, subnet: boolean): Rule[] {
	if (!Array.isArray(values)) {
		throw new Error(`${field} must be an array.`);
	}
	const rules = values.map((value: unknown) => {
		if (typeof value !== "string") {
			throw new Error(`Invalid value in ${field}.`);
		}
		const [address = "", prefix, ...extra] = value.split("/");
		const family = addressFamily(address, field);
		const bits = family === 4 ? 32 : 128;
		if (
			extra.length > 0 ||
			(subnet ? !/^[1-9][0-9]{0,2}$/u.test(prefix ?? "") : prefix !== undefined) ||
			Number(prefix) > bits
		) {
			throw new Error(`Invalid prefix in ${field}.`);
		}
		const canonical = family === 4 ? address : canonicalIpv6(address);
		const length = prefix === undefined ? bits : Number(prefix);
		if (subnet && networkAddress(canonical, family, length) !== canonical) {
			throw new Error(`Use network addresses in ${field}.`);
		}
		return { family, source: `${canonical}/${length}` };
	});
	const unique = new Set(rules.map((rule) => rule.source));
	if (unique.size !== rules.length) {
		throw new Error(`Use distinct entries in ${field}.`);
	}
	if (subnet && rules.length === 0) {
		throw new Error(`Specify at least one network in ${field}.`);
	}
	if (!subnet && new Set(rules.map((rule) => rule.family)).size !== rules.length) {
		throw new Error(`Use at most one address per IP family in ${field}.`);
	}
	return rules;
}

function declaration(config: unknown) {
	if (
		typeof config !== "object" ||
		config === null ||
		!("sshVpnCidrs" in config) ||
		!("monitoringAddresses" in config) ||
		!("k3s" in config) ||
		!("http3" in config) ||
		typeof config.k3s !== "boolean" ||
		typeof config.http3 !== "boolean" ||
		Object.keys(config).some(
			(key) =>
				![
					"sshVpnCidrs",
					"monitoringAddresses",
					"k3s",
					"http3",
					"publicInterface",
					"podCidrs",
					"serviceCidrs",
				].includes(key),
		)
	) {
		throw new Error(
			"Use sshVpnCidrs, monitoringAddresses, k3s, http3, optional publicInterface, and on a k3s host podCidrs and serviceCidrs in the firewall configuration.",
		);
	}
	const ssh = sources(config.sshVpnCidrs, "sshVpnCidrs", true);
	const monitoring = sources(config.monitoringAddresses, "monitoringAddresses", false);
	const declared = { ssh, monitoring, k3s: config.k3s, http3: config.http3 };
	const pods = "podCidrs" in config;
	const services = "serviceCidrs" in config;
	if (!config.k3s && (pods || services)) {
		throw new Error("Declare podCidrs and serviceCidrs only on a k3s host.");
	}
	// A policy that the previous release confirmed or left pending declares neither key. It stays a
	// valid recovery target with no sandbox ICMP table; --check and --apply refuse it as the current policy.
	if (!pods && !services) {
		return { ...declared, cluster: null, undeclared: config.k3s };
	}
	if (!pods || !services) {
		throw new Error("Declare both podCidrs and serviceCidrs on a k3s host.");
	}
	return {
		...declared,
		cluster: clusterNetworks(config.podCidrs, config.serviceCidrs),
		undeclared: false,
	};
}

function familiesOf(networks: Rule[]) {
	return families
		.filter((family) => networks.some((network) => network.family === family))
		.join(",");
}

/** The Pod and Service networks: of the same IP families, and no wider than a /8 or an IPv6 /32. */
function clusterNetworks(podCidrs: unknown, serviceCidrs: unknown) {
	const pods = sources(podCidrs, "podCidrs", true);
	const services = sources(serviceCidrs, "serviceCidrs", true);
	for (const { family, source = "" } of [...pods, ...services]) {
		if (Number(source.split("/")[1]) < (family === 4 ? 8 : 32)) {
			throw new Error(
				"Use Pod and Service networks no wider than an IPv4 /8 or an IPv6 /32 in podCidrs and serviceCidrs.",
			);
		}
	}
	if (familiesOf(pods) !== familiesOf(services)) {
		throw new Error("Use the same IP families in podCidrs and serviceCidrs.");
	}
	return { pods, services };
}

/** The operator's policy of a k3s host must declare its Pod and Service networks. */
export function declarationDrift(config: unknown): Problem[] {
	return declaration(config).undeclared
		? [sandboxIcmpProblem("Declare podCidrs and serviceCidrs in the policy of this k3s host.")]
		: [];
}

export function rulesFor(config: unknown): Rule[] {
	const { ssh, monitoring, k3s, http3 } = declaration(config);
	return [
		...ssh.map((source) => ({ ...source, port: 22, protocol: "tcp" as const })),
		...monitoring.map((source) => ({ ...source, port: 9100, protocol: "tcp" as const })),
		{ port: 80, protocol: "tcp" },
		{ port: 443, protocol: "tcp" },
		...(http3 ? [{ port: 443, protocol: "udp" as const }] : []),
		...(k3s ? [{ device: "cni0" }, { device: "flannel.1" }] : []),
	];
}

/** A network as nft prints it: a host prefix as a bare address. */
function nftAddress({ family, source = "" }: Rule) {
	return source.replace(family === 4 ? /\/32$/u : /\/128$/u, "");
}

const clearSandboxIcmp = `add table inet ${sandboxIcmpName}\ndelete table inet ${sandboxIcmpName}\n`;

/**
 * The table that drops ICMP echo requests from the Pod networks to every address outside the Pod and
 * Service networks, or null for a policy without them. NetworkPolicy cannot select ICMP, and gVisor ignores
 * net.ipv4.ping_group_range. The base chain hooks prerouting at raw priority, so it runs before the
 * iptables chains of k3s and kube-router and before Service address translation.
 * The text is in the form that `nft list table` prints, so that the check can compare the two.
 */
export function sandboxIcmpTable(config: unknown): string | null {
	const { cluster } = declaration(config);
	return cluster === null ? null : renderSandboxIcmp(cluster);
}

/** The sandbox ICMP table for a cluster's Pod and Service networks, validated as in a policy. */
export function clusterSandboxIcmpTable(podCidrs: string[], serviceCidrs: string[]): string {
	return renderSandboxIcmp(clusterNetworks(podCidrs, serviceCidrs));
}

function renderSandboxIcmp(cluster: ReturnType<typeof clusterNetworks>): string {
	const inside = [...cluster.pods, ...cluster.services];
	const drops = cluster.pods.map((pod) => {
		const ip = pod.family === 4 ? "ip" : "ip6";
		const icmp = pod.family === 4 ? "icmp" : "icmpv6";
		const outside = inside
			.filter(({ family }) => family === pod.family)
			.map((network) => `${ip} daddr != ${nftAddress(network)}`);
		return `\t\t${[`${ip} saddr ${nftAddress(pod)}`, ...outside, `${icmp} type echo-request drop`].join(" ")}`;
	});
	return [
		`table inet ${sandboxIcmpName} {`,
		"\tchain prerouting {",
		"\t\ttype filter hook prerouting priority raw; policy accept;",
		...drops,
		"\t}",
		"}",
		"",
	].join("\n");
}

/** The file that `--apply` saves and the boot unit loads: it replaces the table in one transaction. */
export function sandboxIcmpScript(table: string) {
	return `${clearSandboxIcmp}${table}`;
}

type UnitProperty =
	| "ActiveState"
	| "DropInPaths"
	| "ExecStart"
	| "ExecReload"
	| "ExecStartPost"
	| "ExecStartPre"
	| "ExecStop"
	| "ExecStopPost"
	| "FragmentPath"
	| "NeedDaemonReload"
	| "LoadState"
	| "Result"
	| "SubState"
	| "UnitFileState";

interface SandboxIcmpHost {
	/** The live table as `nft list table` prints it, or null when it is absent. */
	live: () => string | null;
	/** The saved table file, or null when it is absent. */
	saved: () => string | null;
	/** A property of the boot unit, as `systemctl show --value` prints it. */
	unit: (property: UnitProperty) => string;
}

const sandboxIcmpHost: SandboxIcmpHost = {
	live() {
		if (
			!existsSync(nft) ||
			!run(nft, ["list", "tables"]).split("\n").includes(`table inet ${sandboxIcmpName}`)
		) {
			return null;
		}
		return run(nft, ["list", "table", "inet", sandboxIcmpName]);
	},
	saved: () => (existsSync(sandboxIcmpFile) ? readFileSync(sandboxIcmpFile, "utf8") : null),
	unit: (property) => unitState(sandboxIcmpUnit, property),
};

/**
 * The release's boot unit, byte for byte (deploy/host-firewall/hephaestus-sandbox-icmp.service). The script
 * runs from /usr/local/libexec without the repository, so it carries the text; a test keeps the two equal.
 * A unit file can change more than its command, such as the condition that lets boot skip it.
 */
export const sandboxIcmpUnitText = `[Unit]
Description=Drop ICMP echo requests from the Pod network to outside the cluster
DefaultDependencies=no
After=local-fs.target nftables.service
Wants=network-pre.target
Before=network-pre.target k3s.service k3s-agent.service
ConditionPathExists=/etc/hephaestus/host-firewall-sandbox-icmp.nft

[Service]
Type=oneshot
RemainAfterExit=yes
ExecStart=/usr/sbin/nft --file /etc/hephaestus/host-firewall-sandbox-icmp.nft

[Install]
WantedBy=sysinit.target
`;

/** Commands that the release's unit does not have. systemd shows what it loaded, whatever the file holds now. */
const sandboxIcmpOtherCommands = [
	"ExecStartPre",
	"ExecStartPost",
	"ExecReload",
	"ExecStop",
	"ExecStopPost",
] as const;

function fileText(file: string) {
	return file !== "" && existsSync(file) ? readFileSync(file, "utf8") : null;
}

/**
 * The boot unit is the release's: its unit file holds the release's text, systemd has loaded that file
 * (no daemon reload pending), and the loaded unit runs only one ExecStart that loads the saved file, with
 * no drop-in. A loaded unit that differs from its file in another way lasts until the next boot, which
 * loads the file; the live table check covers the time until then.
 */
function sandboxIcmpUnitDefinitionDrift(unit: SandboxIcmpHost["unit"]): Problem[] {
	const command = unit("ExecStart");
	return command.startsWith(`{ path=${nft} ; argv[]=${nft} --file ${sandboxIcmpFile} ; `) &&
		command.split("argv[]=").length === 2 &&
		unit("DropInPaths") === "" &&
		unit("NeedDaemonReload") === "no" &&
		sandboxIcmpOtherCommands.every((property) => unit(property) === "") &&
		fileText(unit("FragmentPath")) === sandboxIcmpUnitText
		? []
		: [
				sandboxIcmpProblem(
					`${sandboxIcmpUnit} differs from the unit of the release or has a drop-in.`,
				),
			];
}

/**
 * The boot unit is enabled, runs the release's command, and did not fail since boot. Only boot starts
 * it; apply loads the table itself. So the unit is active (RemainAfterExit) after a boot that loaded the
 * table, and inactive on a host that has not restarted since the unit was installed. Both pass: the live
 * table check proves the table that holds now, and the unit's definition proves the next boot.
 */
function sandboxIcmpUnitDrift(unit: SandboxIcmpHost["unit"]): Problem[] {
	const problems: Problem[] = [];
	if (unit("UnitFileState") !== "enabled") {
		problems.push(sandboxIcmpProblem(`${sandboxIcmpUnit} is not enabled.`));
	}
	if (!["active", "inactive"].includes(unit("ActiveState")) || unit("Result") !== "success") {
		problems.push(sandboxIcmpProblem(`${sandboxIcmpUnit} failed to load the sandbox ICMP table.`));
	}
	return [...problems, ...sandboxIcmpUnitDefinitionDrift(unit)];
}

function ruleLines(table: string) {
	return table
		.split("\n")
		.map((line) => line.trim())
		.filter(Boolean)
		.join("\n");
}

function sandboxIcmpProblem(message: string): Problem {
	return { reason: "sandbox_icmp", message };
}

export function sandboxIcmpDrift(config: unknown, host = sandboxIcmpHost): Problem[] {
	try {
		const table = sandboxIcmpTable(config);
		const live = host.live();
		if (table === null) {
			return live === null && host.saved() === null
				? []
				: [sandboxIcmpProblem("The policy has no sandbox ICMP table, but this host has one.")];
		}
		const problems: Problem[] = [];
		if (live === null || ruleLines(live) !== ruleLines(table)) {
			problems.push(sandboxIcmpProblem("The live sandbox ICMP table differs from the policy."));
		}
		if (host.saved() !== sandboxIcmpScript(table)) {
			problems.push(
				sandboxIcmpProblem(`The saved sandbox ICMP table in ${sandboxIcmpFile} differs.`),
			);
		}
		return [...problems, ...sandboxIcmpUnitDrift(host.unit)];
	} catch (error) {
		return [
			sandboxIcmpProblem(
				`Could not verify the sandbox ICMP table. ${error instanceof Error ? error.message : String(error)}`,
			),
		];
	}
}

export function publicInterface(config: unknown, defaultRoute: () => string) {
	const names = [
		...new Set(
			Array.from(defaultRoute().matchAll(/\bdev (?<name>\S+)/gu), (match) => match.groups?.name),
		),
	];
	const [name] = names;
	if (
		names.length !== 1 ||
		typeof name !== "string" ||
		!/^[a-zA-Z0-9][a-zA-Z0-9_.-]{0,14}$/u.test(name) ||
		["all", "default", "lo", "cni0", "flannel.1"].includes(name)
	) {
		throw new Error("The IPv4 default routes must use one public interface.");
	}
	if (
		typeof config === "object" &&
		config !== null &&
		"publicInterface" in config &&
		config.publicInterface !== name
	) {
		throw new Error(`Set publicInterface to ${name}, the IPv4 default-route interface.`);
	}
	return name;
}

function strictReversePath(all: string, device: string) {
	const global = all.trim();
	return (global === "0" || global === "1") && device.trim() === "1";
}

function savedReversePath(contents: string, device: string) {
	// A dot in an interface name is literal in slash notation and escaped as '/' in dot notation.
	const keys = new Set([
		`net/ipv4/conf/${device}/rp_filter`,
		`net.ipv4.conf.${device.replaceAll(".", "/")}.rp_filter`,
	]);
	const line = contents.split("\n").findLast((entry) => {
		const key = entry.split("=", 1)[0]?.trim().replace(/^-/u, "");
		return entry.includes("=") && key !== undefined && keys.has(key);
	});
	return line?.slice(line.indexOf("=") + 1) ?? "";
}

export function reversePathDrift(
	config: unknown,
	defaultRoute = () => run("/usr/sbin/ip", ["-o", "-4", "route", "show", "default"]),
	read = (file: string) => readFileSync(file, "utf8"),
): Problem[] {
	const problems: Problem[] = [];
	try {
		const device = publicInterface(config, defaultRoute);
		const knobs = "/proc/sys/net/ipv4/conf";
		if (!strictReversePath(read(`${knobs}/all/rp_filter`), read(`${knobs}/${device}/rp_filter`))) {
			problems.push({
				reason: "reverse_path_filter",
				message:
					"Set strict IPv4 reverse-path filtering on the public interface. The global value must be 0 or 1.",
			});
		}
		const saved = read(reversePathFile);
		if (!strictReversePath(savedReversePath(saved, "all"), savedReversePath(saved, device))) {
			problems.push({
				reason: "reverse_path_filter",
				message: `Save the global and public interface reverse-path settings in ${reversePathFile}.`,
			});
		}
	} catch (error) {
		problems.push({
			reason: "reverse_path_filter",
			message: `Could not verify IPv4 reverse-path filtering. ${error instanceof Error ? error.message : String(error)}`,
		});
	}
	return problems;
}

export function ufwArgs(rule: Rule): string[] {
	if (rule.device !== undefined) {
		return ["allow", "in", "on", rule.device];
	}
	if (rule.source === undefined) {
		return ["allow", `${String(rule.port)}/${String(rule.protocol)}`];
	}
	if (rule.port === undefined) {
		return ["allow", "from", rule.source];
	}
	return [
		"allow",
		"from",
		rule.source,
		"to",
		"any",
		"port",
		String(rule.port),
		"proto",
		String(rule.protocol),
	];
}

function setting(contents: string, name: string): string | undefined {
	const entries = contents.split("\n").filter((line) => line.startsWith(`${name}=`));
	return entries.length === 1
		? entries[0]?.slice(name.length + 1).replace(/^"(?<value>[^"]*)"$/u, "$1")
		: undefined;
}

function run(command: string, args: string[], input?: string): string {
	try {
		return execFileSync(command, args, {
			encoding: "utf8",
			env: { ...process.env, LC_ALL: "C" },
			timeout: 15_000,
			maxBuffer: 16 * 1024 * 1024,
			input,
			stdio: [input === undefined ? "ignore" : "pipe", "pipe", "pipe"],
		}).trim();
	} catch (error) {
		const detail =
			error instanceof Error && "stderr" in error && typeof error.stderr === "string"
				? error.stderr.trim()
				: "";
		throw new Error(
			[`Could not complete ${command} ${args[0] ?? ""}.`, detail].filter(Boolean).join("\n"),
			{ cause: error },
		);
	}
}

function unitState(unit: string, property: UnitProperty) {
	return run(systemctl, ["show", "--value", `--property=${property}`, unit]);
}

export function savedDrift(contents: string, family: Family, rules: Rule[]) {
	const prefix = family === 4 ? "ufw" : "ufw6";
	const input = `${prefix}-user-input`;
	const hostPrefix = family === 4 ? /\/32$/u : /\/128$/u;
	const wanted = rules
		.filter((rule) => rule.family === undefined || rule.family === family)
		.map((rule) =>
			[
				"-A",
				input,
				...(rule.device === undefined ? [] : ["-i", rule.device]),
				...(rule.protocol === undefined ? [] : ["-p", rule.protocol, "--dport", String(rule.port)]),
				...(rule.source === undefined ? [] : ["-s", rule.source.replace(hostPrefix, "")]),
				"-j",
				"ACCEPT",
			].join(" "),
		)
		.toSorted();
	const actual = contents
		.split("\n")
		.filter((line) => line.startsWith(`-A ${input} `))
		.map((line) =>
			line.replace(
				/ -s (?<source>\S+)/u,
				(_match, source: string) => ` -s ${source.replace(hostPrefix, "")}`,
			),
		)
		.toSorted();
	return (
		actual.join("\n") !== wanted.join("\n") ||
		contents.split("\n").some((line) => /^-A ufw6?-user-(?:forward|output) /u.test(line))
	);
}

function liveRule(rule: Rule, chain: string): string {
	return [
		"-A",
		chain,
		...(rule.source === undefined ? [] : ["-s", rule.source]),
		...(rule.device === undefined ? [] : ["-i", rule.device]),
		...(rule.protocol === undefined
			? []
			: ["-p", rule.protocol, "-m", rule.protocol, "--dport", String(rule.port)]),
		"-j",
		"ACCEPT",
	].join(" ");
}

export function liveDrift(
	lines: string[],
	family: Family,
	rules: Rule[],
	guarded = false,
): string[] {
	const prefix = family === 4 ? "ufw" : "ufw6";
	const input = `${prefix}-user-input`;
	const familyRules = rules.filter((rule) => rule.family === undefined || rule.family === family);
	const wanted = familyRules
		.map((rule) => liveRule(rule, input))
		.toSorted((left, right) => left.localeCompare(right));
	const actual = lines
		.filter((line) => line.startsWith(`-A ${input} `))
		.toSorted((left, right) => left.localeCompare(right));
	const problems: string[] = [];
	for (const { chain, policy } of defaults) {
		const before = `${prefix}-before-${chain.toLowerCase()}`;
		const user = `${prefix}-user-${chain.toLowerCase()}`;
		if (
			!lines.includes(`-P ${chain} ${policy}`) ||
			!lines.includes(`-A ${chain} -j ${before}`) ||
			!lines.includes(`-A ${before} -j ${user}`)
		) {
			problems.push(`IPv${family} UFW ${chain} chain or policy differs.`);
		}
		if (chain !== "INPUT" && lines.some((line) => line.startsWith(`-A ${user} `))) {
			problems.push(`IPv${family} UFW ${chain} has extra rules.`);
		}
	}
	if (actual.join("\n") !== wanted.join("\n")) {
		problems.push(`IPv${family} live UFW input rules differ.`);
	}
	if (
		lines.some((line) => unmanagedInputRule(line, prefix, family)) ||
		notLocalDrift(lines, prefix)
	) {
		problems.push(`IPv${family} has an unmanaged input rule.`);
	}
	if (
		lines.some(
			(line) =>
				line.startsWith("-A FORWARD ") && unmanagedForwardRule(withoutComment(line), prefix),
		)
	) {
		problems.push(`IPv${family} has an unmanaged forwarding rule.`);
	}
	if (!guarded && lines.includes(`-A INPUT -j ${recoveryChain}`)) {
		problems.push(`IPv${family} has an active emergency firewall guard.`);
	}
	if (
		deniesBefore(lines, "INPUT", `${prefix}-before-input`, familyRules) ||
		deniesBefore(lines, `${prefix}-before-input`, input) ||
		(lines
			.slice(0, Math.max(lines.indexOf(`-A INPUT -j ${prefix}-before-input`), 0))
			.includes(`-A INPUT -j ${prefix}-before-logging-input`) &&
			deniesBefore(lines, `${prefix}-before-logging-input`))
	) {
		problems.push(`IPv${family} has an input deny before the required UFW rules.`);
	}
	return problems;
}

function deniesBefore(lines: string[], chain: string, next?: string, rules?: Rule[]) {
	const hook = next === undefined ? lines.length : lines.indexOf(`-A ${chain} -j ${next}`);
	return lines
		.slice(0, Math.max(hook, 0))
		.some((line) => inputDeny(line, chain, next !== undefined, rules));
}

function inputDeny(line: string, chain: string, returns: boolean, rules?: Rule[]) {
	const rule = withoutComment(line);
	return (
		rule.startsWith(`-A ${chain} `) &&
		(/ -[jg] (?:DROP|REJECT)(?: |$)/u.test(rule) || (returns && / -j RETURN(?: |$)/u.test(rule))) &&
		rule !== `-A ${chain} -m conntrack --ctstate INVALID -j DROP` &&
		rule !== `-A ${chain} -m rt --rt-type 0 -j DROP` &&
		(rules === undefined || denyCanBlockInput(rule, rules))
	);
}

function denyCanBlockInput(line: string, rules: Rule[]) {
	const scope =
		/^-A INPUT -i (?<device>[\w.:-]+) -p (?<protocol>tcp|udp) -m (?:tcp|udp|multiport) --dports? (?<ports>\d+(?:,\d+)*) -j (?:DROP|REJECT|RETURN)(?: |$)/u.exec(
			line,
		)?.groups;
	if (scope?.device === undefined || scope.ports === undefined) {
		return true;
	}
	// k3s reaches INPUT from its Pod and overlay interfaces. Keep unrelated ingress denies.
	const ports = new Set(scope.ports.split(",").map(Number));
	return rules.some(
		(rule) =>
			rule.device === scope.device ||
			(rule.port !== undefined && rule.protocol === scope.protocol && ports.has(rule.port)),
	);
}

function withoutComment(line: string) {
	return line.replaceAll(/ -m comment --comment (?:"(?:[^"\\]|\\.)*"|[^"\s]+)/gu, "");
}

function notLocalDrift(lines: string[], prefix: string) {
	const chain = `${prefix}-not-local`;
	const rules = lines.filter((line) => line.startsWith(`-A ${chain} `)).map(withoutComment);
	if (rules.length === 0 && !lines.includes(`-A ${prefix}-before-input -j ${chain}`)) {
		return false;
	}
	// The early returns are what keep the final drop from blocking traffic to this host.
	const stock = [
		...["LOCAL", "MULTICAST", "BROADCAST"].map(
			(type) => `-m addrtype --dst-type ${type} -j RETURN`,
		),
		`-m limit --limit 3/min --limit-burst 10 -j ${prefix}-logging-deny`,
		"-j DROP",
	];
	return rules.join("\n") !== stock.map((rule) => `-A ${chain} ${rule}`).join("\n");
}

function unmanagedInputRule(line: string, prefix: string, family: Family) {
	const [action, chain] = line.split(" ");
	const policyRule = withoutComment(line);
	const target = / -[jg] (?<jump>\S+)/u.exec(policyRule)?.groups?.jump;
	if (action !== "-A" || chain === undefined || target === undefined) {
		return false;
	}
	const match = policyRule.slice(`-A ${chain} `.length);
	if (chain === "INPUT") {
		return unmanagedKernelInputRule(match, target, prefix);
	}
	const hookName = chain.startsWith(`${prefix}-`) ? chain.slice(prefix.length + 1) : "";
	const observabilityOnly = target === "LOG" || target === "RETURN";
	if (logOnlyChains.some((name) => hookName === name)) {
		return (
			!observabilityOnly &&
			!(hookName === "before-logging-input" && ["DROP", "REJECT"].includes(target))
		);
	}
	if (hookName === "before-input") {
		return unmanagedBeforeInputRule(match, target, prefix, family);
	}
	switch (hookName) {
		case "after-input": {
			return !observabilityOnly && target !== `${prefix}-skip-to-policy-input`;
		}
		case "skip-to-policy-input": {
			return match !== "-j DROP";
		}
		case "user-limit": {
			return (
				!observabilityOnly &&
				match !== `-j REJECT --reject-with ${family === 4 ? "icmp" : "icmp6"}-port-unreachable`
			);
		}
		case "user-limit-accept": {
			return match !== "-j ACCEPT";
		}
		default: {
			// Stock user-input and not-local paths are compared separately, in order where needed.
			return false;
		}
	}
}

function unmanagedBeforeInputRule(rule: string, target: string, prefix: string, family: Family) {
	return (
		!["DROP", "REJECT", "RETURN", "LOG"].includes(target) &&
		![
			`-j ${prefix}-not-local`,
			`-j ${prefix}-user-input`,
			`-m conntrack --ctstate INVALID -j ${prefix}-logging-deny`,
		].includes(rule) &&
		!(target === "ACCEPT" && standardBeforeInputAccept(rule, family))
	);
}

function unmanagedKernelInputRule(rule: string, target: string, prefix: string) {
	// kube-router marks traffic already admitted by its NetworkPolicies.
	return (
		rule !== "-m mark --mark 0x20000/0x20000 -j ACCEPT" &&
		rule !== "-i lo -j ACCEPT" &&
		rule !== `-j ${recoveryChain}` &&
		!inputHooks.some((name) => rule === `-j ${prefix}-${name}-input`) &&
		![
			"DROP",
			"REJECT",
			"RETURN",
			"LOG",
			"KUBE-ROUTER-INPUT",
			"KUBE-FIREWALL",
			"KUBE-PROXY-FIREWALL",
			"KUBE-NODEPORTS",
			"KUBE-EXTERNAL-SERVICES",
			"KUBE-SERVICES",
		].includes(target)
	);
}

export function blockedByBuiltInRules(lines: string[], family: Family, rules: Rule[]) {
	const prefix = family === 4 ? "ufw" : "ufw6";
	const inputHook = lines.indexOf(`-A INPUT -j ${prefix}-before-input`);
	const familyRules = rules.filter((rule) => rule.family === undefined || rule.family === family);
	return lines.filter((line, index) => {
		if (line.startsWith("-A INPUT ")) {
			return (
				unmanagedInputRule(line, prefix, family) ||
				((inputHook === -1 || index < inputHook) && inputDeny(line, "INPUT", true, familyRules))
			);
		}
		return line.startsWith("-A FORWARD ") && unmanagedForwardRule(withoutComment(line), prefix);
	});
}

function unmanagedForwardRule(line: string, prefix: string) {
	const rule = line.slice("-A FORWARD ".length);
	const target = / -[jg] (?<jump>\S+)/u.exec(line)?.groups?.jump;
	return (
		target !== undefined &&
		![
			"KUBE-ROUTER-FORWARD",
			"KUBE-FORWARD",
			"KUBE-PROXY-FIREWALL",
			"KUBE-EXTERNAL-SERVICES",
			"KUBE-SERVICES",
			"FLANNEL-FWD",
		].includes(target) &&
		![
			"-j DOCKER-USER",
			"-j DOCKER-FORWARD",
			"-m mark --mark 0x20000/0x20000 -j ACCEPT",
			`-j ${recoveryChain}-FORWARD`,
		].includes(rule) &&
		!inputHooks.some((name) => rule === `-j ${prefix}-${name}-forward`) &&
		!/^-o (?:docker0|br-[a-f0-9]{12}) (?:-j DOCKER|-m conntrack --ctstate RELATED,ESTABLISHED -j ACCEPT)$/u.test(
			rule,
		) &&
		!/^-i (?<bridge>docker0|br-[a-f0-9]{12}) (?:! )?-o \k<bridge> -j ACCEPT$/u.test(rule)
	);
}

function standardBeforeInputAccept(rule: string, family: Family) {
	const match = rule.slice(0, -" -j ACCEPT".length);
	if (
		match === "-i lo" ||
		match === "-m conntrack --ctstate RELATED,ESTABLISHED" ||
		(family === 4 ? match.startsWith("-p icmp ") : /^(?:-s fe80::\/10 )?-p ipv6-icmp /u.test(match))
	) {
		return true;
	}
	return (
		family === 4
			? [
					"-p udp -m udp --sport 67 --dport 68",
					"-d 224.0.0.251/32 -p udp -m udp --dport 5353",
					"-d 239.255.255.250/32 -p udp -m udp --dport 1900",
				]
			: [
					"-s fe80::/10 -d fe80::/10 -p udp -m udp --sport 547 --dport 546",
					"-d ff02::fb/128 -p udp -m udp --dport 5353",
					"-d ff02::f/128 -p udp -m udp --dport 1900",
				]
	).includes(match);
}

export function conflictingSnapshot(unit: string, ipv4: boolean, ipv6: boolean) {
	return ["enabled", "enabled-runtime"].includes(unit) && (ipv4 || ipv6);
}

function snapshotDrift() {
	if (
		conflictingSnapshot(
			unitState("netfilter-persistent.service", "UnitFileState"),
			existsSync("/etc/iptables/rules.v4"),
			existsSync("/etc/iptables/rules.v6"),
		)
	) {
		return "netfilter-persistent is enabled with a saved rules snapshot. Retire the snapshot before applying UFW.";
	}
	return null;
}

export function settingsDrift(configuration: string, ufwConfig: string, unit: string): Problem[] {
	const problems: Problem[] = [];
	if (setting(configuration, "IPV6") !== "yes") {
		problems.push({ reason: "ipv6_disabled", message: "UFW IPv6 support is disabled." });
	}
	if (setting(ufwConfig, "ENABLED") !== "yes" || unit !== "enabled") {
		problems.push({ reason: "boot_disabled", message: "UFW does not start at boot." });
	}
	for (const { chain, direction, policy } of defaults) {
		if (setting(configuration, `DEFAULT_${chain}_POLICY`) !== policy) {
			problems.push({
				reason: "default_policy",
				message: `The saved UFW default for ${direction} traffic differs.`,
			});
		}
	}
	return problems;
}

interface FirewallState {
	defaultSettings: string;
	ufwConfig: string;
	ufwUnit: string;
	persistenceProblem: string | null;
	bootGuardActive: boolean;
	reversePath: Problem[];
	sandboxIcmp: Problem[];
	filters: Record<Family, { saved: string; live: string[] }>;
}

export function evaluateFirewall(state: FirewallState, rules: Rule[], guarded = false): Problem[] {
	const problems = settingsDrift(state.defaultSettings, state.ufwConfig, state.ufwUnit);
	problems.push(...state.reversePath, ...state.sandboxIcmp);
	if (state.persistenceProblem !== null) {
		problems.push({ reason: "netfilter_persistent", message: state.persistenceProblem });
	}
	if (state.bootGuardActive && !guarded) {
		problems.push({
			reason: "recovery_guard",
			message: "The emergency firewall is active. Verify or restore the host policy.",
		});
	}
	for (const family of families) {
		const { saved, live } = state.filters[family];
		if (savedDrift(saved, family, rules)) {
			problems.push({ reason: "saved_rules", message: `Saved IPv${family} UFW rules differ.` });
		}
		for (const message of liveDrift(live, family, rules, guarded)) {
			problems.push({ reason: "live_rules", message });
		}
	}
	return problems;
}

function familyState(family: Family, path: string) {
	return {
		saved: readFileSync(path, "utf8"),
		live: run(packetFilter[family], ["-w", "5", "-S"]).split("\n"),
	};
}

function bootGuardActive() {
	if (!existsSync(nft)) {
		return existsSync(bootGuard);
	}
	return run(nft, ["list", "tables"]).split("\n").includes(`table inet ${guardTable}`);
}

function drift(rules: Rule[], guarded: boolean, config: unknown): Problem[] {
	return evaluateFirewall(
		{
			defaultSettings: readFileSync(ufwDefaults, "utf8"),
			ufwConfig: readFileSync(ufwFiles["ufw.conf"], "utf8"),
			ufwUnit: unitState("ufw.service", "UnitFileState"),
			persistenceProblem: snapshotDrift(),
			bootGuardActive: bootGuardActive(),
			reversePath: reversePathDrift(config),
			sandboxIcmp: sandboxIcmpDrift(config),
			filters: {
				4: familyState(4, ufwFiles["user.rules"]),
				6: familyState(6, ufwFiles["user6.rules"]),
			},
		},
		rules,
		guarded,
	);
}

function sshConnection(rules: Rule[]) {
	const connection = process.env.SSH_CONNECTION ?? "";
	const [peer = "", peerPort, local, port, extra] = connection.split(" ");
	if (
		port !== "22" ||
		!/^\d+$/u.test(peerPort ?? "") ||
		!isIP(local ?? "") ||
		extra !== undefined
	) {
		throw new Error("Use SSH on port 22 and preserve SSH_CONNECTION through sudo.");
	}
	const family = addressFamily(peer, "SSH_CONNECTION");
	const vpn = new BlockList();
	const sshRules = rules.filter((rule) => rule.port === 22 && rule.family === family);
	for (const rule of sshRules) {
		const [network = "", prefix] = rule.source?.split("/") ?? [];
		vpn.addSubnet(network, Number(prefix), family === 4 ? "ipv4" : "ipv6");
	}
	if (!vpn.check(peer, family === 4 ? "ipv4" : "ipv6")) {
		throw new Error("The SSH client is outside the configured VPN networks.");
	}
	return sshStartedAt(process.ppid, Number(run("/usr/bin/getconf", ["CLK_TCK"])), (pid) =>
		readFileSync(`/proc/${pid}/stat`, "utf8"),
	);
}

export function sshStartedAt(
	parentPid: number,
	tickRate: number,
	readStat: (pid: number) => string,
) {
	// OpenSSH keeps a process for the TCP connection, even when a client multiplexes new sessions.
	let pid = parentPid;
	let started = 0;
	while (pid > 1) {
		const stat = readStat(pid);
		const nameEnd = stat.lastIndexOf(")");
		const name = stat.slice(stat.indexOf("(") + 1, nameEnd);
		const fields = stat.slice(nameEnd + 2).split(" ");
		pid = Number(fields[1]);
		if (pid > 1 && ["sshd", "sshd-session", "sshd-auth"].includes(name)) {
			started = Number(fields[19]) / tickRate;
		}
	}
	if (!Number.isFinite(started) || started <= 0) {
		throw new Error("Cannot verify the age of this SSH connection.");
	}
	return started;
}

export function requireFreshSshConnection(changedAt: number, startedAt: () => number) {
	if (!Number.isFinite(changedAt) || changedAt <= 0 || startedAt() <= changedAt) {
		throw new Error("Open a new SSH connection before confirming.");
	}
}

function replaceFile(
	path: string,
	contents: string,
	metadata?: { uid: number; gid: number; mode: number },
) {
	const temporary = `${path}.hephaestus-${randomUUID()}`;
	try {
		writeFileSync(temporary, contents, { flag: "wx", mode: 0o600, flush: true });
		if (metadata !== undefined) {
			chownSync(temporary, metadata.uid, metadata.gid);
			chmodSync(temporary, metadata.mode % 0o1000);
		}
		renameSync(temporary, path);
		syncParent(path);
	} finally {
		rmSync(temporary, { force: true });
	}
}

function syncParent(path: string) {
	if (process.platform === "linux") {
		const directory = openSync(nodePath.dirname(path), "r");
		try {
			fsyncSync(directory);
		} finally {
			closeSync(directory);
		}
	}
}

const packetFilter = { 4: "/usr/sbin/iptables", 6: "/usr/sbin/ip6tables" } as const;

interface Change {
	id: string;
	policy: unknown;
	started?: true;
	changedAt?: number;
}

interface RecoveryRuntime {
	directory: string;
	pending: string;
	confirmed: string;
	config: string;
	bootGuard: string;
	sandboxIcmp: string;
	defaultsPath: string;
	execute: typeof run;
	drift: (rules: Rule[], guarded: boolean, config: unknown) => Problem[];
}

interface ChangeRuntime extends RecoveryRuntime {
	unitState: typeof unitState;
	snapshotDrift: typeof snapshotDrift;
	reversePathDrift: (config: unknown) => Problem[];
	sshConnection: typeof sshConnection;
	uptime: () => number;
}

const hostRecovery: ChangeRuntime = {
	directory: recoveryDirectory,
	pending,
	confirmed,
	config: fallbackConfig,
	bootGuard,
	sandboxIcmp: sandboxIcmpFile,
	defaultsPath: ufwDefaults,
	execute: run,
	drift,
	unitState,
	snapshotDrift,
	reversePathDrift,
	sshConnection,
	uptime: () => Number(readFileSync("/proc/uptime", "utf8").split(" ")[0]),
};

function readChange(file: string): Change | undefined {
	if (!existsSync(file)) {
		return undefined;
	}
	const data: unknown = JSON.parse(readFileSync(file, "utf8"));
	if (
		typeof data !== "object" ||
		data === null ||
		!("id" in data) ||
		typeof data.id !== "string" ||
		!("policy" in data) ||
		("started" in data && data.started !== true) ||
		("changedAt" in data &&
			(typeof data.changedAt !== "number" || !Number.isFinite(data.changedAt)))
	) {
		throw new Error("Invalid saved firewall policy declaration.");
	}
	rulesFor(data.policy);
	return {
		id: data.id,
		policy: data.policy,
		...("started" in data && data.started === true ? { started: true as const } : {}),
		...("changedAt" in data && typeof data.changedAt === "number"
			? { changedAt: data.changedAt }
			: {}),
	};
}

function saveChange(file: string, change: Change) {
	replaceFile(file, JSON.stringify(change));
}

const clearGuardTable = `add table inet ${guardTable}\ndelete table inet ${guardTable}\n`;

export function bootGuardRules(vpn: Rule[]) {
	return [
		clearGuardTable.trimEnd(),
		`table inet ${guardTable} {`,
		"  chain input {",
		"    type filter hook input priority -5; policy drop;",
		'    iifname "lo" accept',
		"    ip daddr 127.0.0.0/8 drop",
		"    ip6 daddr ::1 drop",
		"    ct state { established, related } ct direction reply accept",
		"    icmp type destination-unreachable icmp code 4 accept",
		"    icmpv6 type { 2, 134, 135, 136 } accept",
		...vpn
			.filter((rule) => rule.source !== undefined)
			.map(
				(rule) =>
					`    ${rule.family === 4 ? "ip" : "ip6"} saddr ${String(rule.source)} tcp dport 22 accept`,
			),
		"  }",
		"  chain forward {",
		"    type filter hook forward priority -5; policy drop;",
		"  }",
		"}",
		"",
	].join("\n");
}

function prepareBootGuard(runtime: RecoveryRuntime, vpn: Rule[]) {
	const guard = bootGuardRules(vpn);
	runtime.execute(nft, ["--check", "--file", "-"], guard);
	replaceFile(runtime.bootGuard, guard);
}

function loadBootGuard(runtime: RecoveryRuntime) {
	runtime.execute(nft, ["--file", runtime.bootGuard]);
}

function removeBootFilter(runtime: RecoveryRuntime) {
	runtime.execute(nft, ["--file", "-"], clearGuardTable);
}

function clearBootGuard(runtime: RecoveryRuntime) {
	if (existsSync(runtime.bootGuard)) {
		removeBootFilter(runtime);
		rmSync(runtime.bootGuard);
		syncParent(runtime.bootGuard);
	}
}

/**
 * Saves the policy's sandbox ICMP table for the boot unit and loads the rendered table with nft. A
 * policy without the table removes the table and its file. No change starts the unit: what an
 * operator changed in it must not run here.
 */
function loadSandboxIcmp(runtime: RecoveryRuntime, policy: unknown) {
	const table = sandboxIcmpTable(policy);
	if (table === null) {
		runtime.execute(nft, ["--file", "-"], clearSandboxIcmp);
		rmSync(runtime.sandboxIcmp, { force: true });
		syncParent(runtime.sandboxIcmp);
		return;
	}
	const script = sandboxIcmpScript(table);
	replaceFile(runtime.sandboxIcmp, script);
	runtime.execute(nft, ["--file", "-"], script);
}

/**
 * The table cannot cut SSH or web traffic, so a rebuild keeps the restored UFW policy when the table
 * does not load. The policy check then reports sandbox_icmp.
 */
function tryLoadSandboxIcmp(runtime: RecoveryRuntime, policy: unknown) {
	try {
		loadSandboxIcmp(runtime, policy);
	} catch (error) {
		console.error(
			`Could not load the sandbox ICMP table. The UFW policy stays in place. ${error instanceof Error ? error.message : String(error)}`,
		);
	}
}

function finishRecovery(runtime: RecoveryRuntime) {
	clearBootGuard(runtime);
	rmSync(runtime.pending, { force: true });
	syncParent(runtime.pending);
}

export function recoveryCommand(directory: string): string[] {
	return [
		"/usr/bin/flock",
		lock,
		process.execPath,
		nodePath.join(directory, "host-firewall.ts"),
		"--restore-ufw",
	];
}

export function recoveryFilter(family: Family, rules: Rule[], existing: string) {
	const forwardChain = `${recoveryChain}-FORWARD`;
	const inputHook = `INPUT -j ${recoveryChain}`;
	const forwardHook = `FORWARD -j ${forwardChain}`;
	const hooks = new Set([inputHook, forwardHook]);
	const previousHooks = existing
		.split("\n")
		.filter((line) => line.startsWith("-A ") && hooks.has(line.slice(3)))
		.map((line) => `-D ${line.slice(3)}`);
	const inputRules = rules.filter((rule) => rule.family === undefined || rule.family === family);
	const devices = inputRules.flatMap(({ device }) => (device === undefined ? [] : [device]));
	const established = "-m conntrack --ctstate RELATED,ESTABLISHED";
	return [
		"*filter",
		`:${recoveryChain} - [0:0]`,
		`:${forwardChain} - [0:0]`,
		"-P INPUT DROP",
		"-P FORWARD DROP",
		...previousHooks,
		`-A ${recoveryChain} -i lo -j ACCEPT`,
		// Keep loopback services private even before k3s inspects the packet.
		`-A ${recoveryChain} -d ${family === 4 ? "127.0.0.0/8" : "::1/128"} -j DROP`,
		`-A ${recoveryChain} ${established}${rules.every(({ port }) => port === 22) ? " --ctdir REPLY" : ""} -j ACCEPT`,
		// Router advertisements, neighbor discovery and packet-too-big keep IPv6 SSH usable.
		...(family === 6
			? [2, 134, 135, 136].map(
					(type) => `-A ${recoveryChain} -p ipv6-icmp --icmpv6-type ${type} -j ACCEPT`,
				)
			: [`-A ${recoveryChain} -p icmp --icmp-type 3/4 -j ACCEPT`]),
		...inputRules.map((rule) => liveRule(rule, recoveryChain)),
		`-A ${recoveryChain} -j DROP`,
		// Leave admitted forwarding with k3s so its network policies still apply.
		...(devices.length === 0
			? []
			: [
					`-A ${forwardChain} ${established} -j RETURN`,
					...devices.map((device) => `-A ${forwardChain} -i ${device} -j RETURN`),
					...inputRules.flatMap(({ port, protocol }) =>
						protocol !== undefined && (port === 80 || port === 443)
							? [
									`-A ${forwardChain} -p ${protocol} -m conntrack --ctstate DNAT --ctdir ORIGINAL --ctorigdstport ${port} -j RETURN`,
								]
							: [],
					),
				]),
		`-A ${forwardChain} -j DROP`,
		`-I INPUT 1 -j ${recoveryChain}`,
		`-I FORWARD 1 -j ${forwardChain}`,
		"COMMIT",
		"",
	].join("\n");
}

function removeRecoveryFilter(execute: typeof run) {
	for (const family of families) {
		const command = packetFilter[family];
		const rules = execute(command, ["-w", "5", "-S"]).split("\n");
		for (const [chain, base] of [
			[recoveryChain, "INPUT"],
			[`${recoveryChain}-FORWARD`, "FORWARD"],
		] as const) {
			if (rules.includes(`-A ${base} -j ${chain}`)) {
				execute(command, ["-w", "5", "-D", base, "-j", chain]);
				execute(command, ["-w", "5", "-F", chain]);
				execute(command, ["-w", "5", "-X", chain]);
			}
		}
	}
}

function installRecoveryFilters(rules: Rule[], execute: typeof run) {
	const failures: unknown[] = [];
	for (const family of families) {
		const command = packetFilter[family];
		try {
			const existing = execute(command, ["-w", "5", "-S"]);
			execute(
				`${command}-restore`,
				["--noflush", "--wait", "5"],
				recoveryFilter(family, rules, existing),
			);
			const live = execute(command, ["-w", "5", "-S"]).split("\n");
			if (
				!live.includes("-P INPUT DROP") ||
				!live.includes("-P FORWARD DROP") ||
				live.find((line) => line.startsWith("-A INPUT ")) !== `-A INPUT -j ${recoveryChain}` ||
				live.find((line) => line.startsWith("-A FORWARD ")) !==
					`-A FORWARD -j ${recoveryChain}-FORWARD`
			) {
				throw new Error(`IPv${family} emergency firewall guards differ.`);
			}
		} catch (error) {
			failures.push(error);
		}
	}
	if (failures.length > 0) {
		throw new AggregateError(
			failures,
			"Could not verify fail-closed recovery on both IP families.",
		);
	}
}

function setUfwDefault(path: string, name: "IPV6" | "MANAGE_BUILTINS", value: "yes" | "no") {
	const contents = readFileSync(path, "utf8");
	const previous = setting(contents, name);
	if (previous === undefined) {
		throw new Error(`Expected one ${name} setting in the UFW defaults.`);
	}
	if (previous !== value) {
		replaceFile(
			path,
			contents.replace(new RegExp(`^${name}=.*$`, "mu"), `${name}=${value}`),
			statSync(path),
		);
	}
}

function vpnRules(rules: Rule[]) {
	return rules.filter(({ port }) => port === 22);
}

function recoveryVpn(candidate: Rule[], previous: Rule[]) {
	return [
		...new Map(vpnRules([...candidate, ...previous]).map((rule) => [rule.source, rule])).values(),
	];
}

function verifyPolicy(rules: Rule[], runtime: RecoveryRuntime, config: unknown) {
	const problems = runtime.drift(rules, false, config);
	if (problems.length > 0) {
		throw new Error(problems.map(({ message }) => message).join("\n"));
	}
}

class HostPrerequisitesError extends Error {
	override name = "HostPrerequisitesError";
}

interface RebuildOptions {
	fallback?: Rule[];
	emergency?: boolean;
	policy: unknown;
}

function verifyRebuiltPolicy(
	rules: Rule[],
	runtime: RecoveryRuntime,
	{ policy, emergency }: RebuildOptions,
	guarded: boolean,
) {
	// tryLoadSandboxIcmp reports the table; it never holds back the UFW policy.
	const problems = runtime
		.drift(rules, guarded, policy)
		.filter(({ reason }) => reason !== "sandbox_icmp");
	const ufwProblems = problems.filter(
		({ reason }) => reason !== "reverse_path_filter" && reason !== "netfilter_persistent",
	);
	if (ufwProblems.length > 0) {
		throw new Error(ufwProblems.map(({ message }) => message).join("\n"));
	}
	if (emergency !== true && problems.length > 0) {
		throw new HostPrerequisitesError(problems.map(({ message }) => message).join("\n"));
	}
}

function resetUfw(execute: typeof run) {
	try {
		execute(ufw, ["--force", "reset"]);
	} catch (error) {
		// UFW uses a one-second timestamp for its own reset backups.
		if (
			!(error instanceof Error) ||
			!/\.rules\.\d{8}_\d{6}' already exists\. Aborting/u.test(error.message)
		) {
			throw error;
		}
		execute("/usr/bin/sleep", ["1"]);
		execute(ufw, ["--force", "reset"]);
	}
}

function rebuildPolicy(
	rules: Rule[],
	runtime: RecoveryRuntime,
	{ fallback = vpnRules(rules), emergency = false, policy }: RebuildOptions,
) {
	const { execute, defaultsPath } = runtime;
	// UFW reset disables UFW temporarily. Guard the declared traffic while rebuilding.
	installRecoveryFilters(rules, execute);
	try {
		setUfwDefault(defaultsPath, "MANAGE_BUILTINS", "no");
		resetUfw(execute);
		setUfwDefault(defaultsPath, "IPV6", "yes");
		for (const { direction, ufw: action } of defaults) {
			execute(ufw, ["default", action, direction]);
		}
		for (const rule of rules) {
			execute(ufw, ufwArgs(rule));
		}
		execute(ufw, ["--force", "enable"]);
		execute(systemctl, ["enable", "ufw.service"]);
		tryLoadSandboxIcmp(runtime, policy);
		verifyRebuiltPolicy(rules, runtime, { emergency, policy }, true);
		if (emergency) {
			installRecoveryFilters(rules, execute);
		} else {
			removeRecoveryFilter(execute);
			removeBootFilter(runtime);
			verifyRebuiltPolicy(rules, runtime, { policy }, false);
		}
	} catch (error) {
		installRecoveryFilters(fallback, execute);
		throw error;
	}
}

function confirmedPolicy(runtime: RecoveryRuntime) {
	try {
		return readChange(runtime.confirmed) ?? null;
	} catch {
		console.error("Cannot read the last confirmed firewall policy.");
		return null;
	}
}

function configVpn(runtime: RecoveryRuntime) {
	try {
		return vpnRules(rulesFor(readConfig(runtime.config)));
	} catch {
		return [];
	}
}

export function restoreUfw(runtime = hostRecovery) {
	let change: Change | undefined;
	const last = confirmedPolicy(runtime);
	const previous = last === null ? [] : rulesFor(last.policy);
	try {
		change = readChange(runtime.pending);
	} catch (error) {
		const vpn = recoveryVpn(configVpn(runtime), previous);
		if (vpn.length === 0) {
			throw new Error("Cannot recover SSH without a valid VPN declaration. Use the host console.", {
				cause: error,
			});
		}
		prepareBootGuard(runtime, vpn);
		loadBootGuard(runtime);
		installRecoveryFilters(vpn, runtime.execute);
		throw new Error("Cannot read the unconfirmed policy. The emergency guards are active.", {
			cause: error,
		});
	}
	if (change === undefined) {
		return;
	}
	if (change.started !== true) {
		finishRecovery(runtime);
		return;
	}
	const vpn = recoveryVpn(rulesFor(change.policy), [...previous, ...configVpn(runtime)]);
	try {
		if (last === null) {
			throw new Error("No valid firewall policy has been confirmed.");
		}
		if (last.id !== change.id) {
			rebuildPolicy(previous, runtime, { fallback: vpn, policy: last.policy });
			console.log("Restored the last confirmed UFW policy.");
		}
	} catch (error) {
		console.error(error instanceof Error ? error.message : "Could not restore UFW.");
		prepareBootGuard(runtime, vpn);
		loadBootGuard(runtime);
		if (error instanceof HostPrerequisitesError) {
			throw new Error(
				"Restored the last confirmed UFW policy. The emergency guard remains active until the host settings pass.",
				{ cause: error },
			);
		}
		rebuildPolicy(vpn, runtime, { emergency: true, policy: change.policy });
		throw new Error("UFW recovery applied a VPN-only emergency policy. Use the host console.", {
			cause: error,
		});
	}
	finishRecovery(runtime);
}

export function armRecovery(change: Change, runtime = hostRecovery) {
	mkdirSync(runtime.directory, { mode: 0o700, recursive: true });
	copyFileSync(import.meta.filename, nodePath.join(runtime.directory, "host-firewall.ts"));
	saveChange(runtime.pending, change);
	// Recovery uses the same lock. An unarmed change record is safe to replace on the next apply.
	runtime.execute("/usr/bin/systemd-run", [
		`--unit=${rollback}`,
		"--on-active=10min",
		"--timer-property=AccuracySec=1s",
		"--timer-property=RemainAfterElapse=no",
		"--collect",
		"--setenv=HEPHAESTUS_FIREWALL_LOCKED=1",
		...recoveryCommand(runtime.directory),
	]);
}

export function applyAction(
	waiting: boolean,
	hasPendingChange: boolean,
	recoveryState: string,
	policyMatches: () => boolean,
) {
	if ((waiting && hasPendingChange) || ["active", "activating"].includes(recoveryState)) {
		throw new Error("A firewall change is awaiting confirmation or recovery.");
	}
	if (waiting) {
		return "retry";
	}
	return policyMatches() ? "unchanged" : "arm";
}

function applyWithBootGuard(rules: Rule[], runtime: ChangeRuntime, options: RebuildOptions) {
	try {
		rebuildPolicy(rules, runtime, options);
	} catch (error) {
		try {
			loadBootGuard(runtime);
		} catch (guardError) {
			throw new AggregateError(
				[error, guardError],
				`Firewall rebuild failed. ${String(error)}\nCould not load the emergency firewall. ${String(guardError)}`,
				{ cause: guardError },
			);
		}
		throw error;
	}
}

/**
 * The sandbox ICMP table drops only echo requests from the Pod networks, so it cannot cut SSH or web
 * traffic. A change to the table alone needs no UFW reset and no recovery timer.
 */
function applySandboxIcmp(rules: Rule[], runtime: ChangeRuntime, change: Change) {
	requireBootUnits(runtime, change.policy);
	loadSandboxIcmp(runtime, change.policy);
	verifyPolicy(rules, runtime, change.policy);
	saveConfirmed(runtime, change);
	finishRecovery(runtime);
	console.log(
		"Loaded the sandbox ICMP table. UFW matches the host policy. Recorded the confirmed policy.",
	);
}

/** The boot units that load the emergency guard and, on a k3s host, the sandbox ICMP table. */
function requireBootUnits(runtime: ChangeRuntime, policy: unknown) {
	const table = sandboxIcmpTable(policy) !== null;
	for (const unit of table ? [bootGuardUnit, sandboxIcmpUnit] : [bootGuardUnit]) {
		if (runtime.unitState(unit, "UnitFileState") !== "enabled") {
			throw new Error(`Enable ${unit} before applying the firewall policy.`);
		}
	}
	const changed = table
		? sandboxIcmpUnitDefinitionDrift((property) => runtime.unitState(sandboxIcmpUnit, property))
		: [];
	if (changed.length > 0) {
		throw new Error(
			`${changed.map(({ message }) => message).join("\n")}\nInstall the unit of the release before applying the firewall policy.`,
		);
	}
}

/** What apply needs before it reads the firewall: a complete policy and the host prerequisites. */
function requireApplicable(policy: unknown, rules: Rule[], runtime: ChangeRuntime) {
	const undeclared = declarationDrift(policy);
	if (undeclared.length > 0) {
		throw new Error(undeclared.map(({ message }) => message).join("\n"));
	}
	const snapshot = runtime.snapshotDrift();
	if (snapshot !== null) {
		throw new Error(snapshot);
	}
	runtime.sshConnection(rules);
	const reversePath = runtime.reversePathDrift(policy);
	if (reversePath.length > 0) {
		throw new Error(reversePath.map(({ message }) => message).join("\n"));
	}
}

export function apply(policy: unknown, rules: Rule[], runtime = hostRecovery) {
	requireApplicable(policy, rules, runtime);
	for (const family of families) {
		const live = runtime.execute(packetFilter[family], ["-w", "5", "-S"]).split("\n");
		const blocked = blockedByBuiltInRules(live, family, rules);
		if (blocked.length > 0) {
			throw new Error(
				[
					`IPv${family} built-in rules survive UFW reset. Review and remove the conflicting rules first.`,
					...blocked,
				].join("\n"),
			);
		}
	}
	const waiting = runtime.unitState(`${rollback}.timer`, "SubState") === "waiting";
	const previous = waiting ? readChange(runtime.pending) : undefined;
	let problems: Problem[] = [];
	const recoveryAction = applyAction(
		waiting,
		previous?.changedAt !== undefined,
		runtime.unitState(`${rollback}.service`, "ActiveState"),
		() => {
			problems = runtime.drift(rules, false, policy);
			return problems.length === 0;
		},
	);
	const change = { id: previous?.id ?? randomUUID(), policy };
	if (recoveryAction === "arm" && problems.every(({ reason }) => reason === "sandbox_icmp")) {
		applySandboxIcmp(rules, runtime, change);
		return;
	}
	if (recoveryAction === "unchanged") {
		saveConfirmed(runtime, change);
		finishRecovery(runtime);
		console.log("UFW matches the host policy. Recorded the confirmed policy.");
		return;
	}
	requireBootUnits(runtime, policy);
	const declaredVpn = configVpn(runtime);
	if (declaredVpn.length === 0) {
		throw new Error(
			"Provide a readable firewall configuration with VPN networks at /etc/hephaestus/host-firewall.json.",
		);
	}
	const last = confirmedPolicy(runtime);
	const vpn = recoveryVpn(rules, [...declaredVpn, ...(last === null ? [] : rulesFor(last.policy))]);
	if (recoveryAction === "arm") {
		// A new timer can replace an expired one while an earlier change is still incomplete.
		armRecovery(existsSync(runtime.bootGuard) ? { ...change, started: true } : change, runtime);
	} else if (previous === undefined) {
		throw new Error("The waiting recovery unit has no policy declaration.");
	}
	// The boot service reads this file even if a power failure interrupts UFW reset.
	prepareBootGuard(runtime, vpn);
	saveChange(runtime.pending, { ...change, started: true });
	console.log("The recovery timer will reapply the last confirmed UFW policy at its next run:");
	console.log(runtime.execute(systemctl, ["list-timers", "--no-pager", `${rollback}.timer`]));
	applyWithBootGuard(rules, runtime, { fallback: vpn, policy });
	if (runtime.unitState(`${rollback}.timer`, "SubState") !== "waiting") {
		throw new Error("The recovery timer has expired.");
	}
	const changedAt = runtime.uptime();
	if (!Number.isFinite(changedAt) || changedAt <= 0) {
		throw new Error("Cannot record when the firewall changed.");
	}
	saveChange(runtime.pending, { ...change, started: true, changedAt });
	console.log("Open a new SSH connection and run --confirm before the recovery timer expires.");
}

function saveConfirmed(runtime: RecoveryRuntime, change: Change) {
	mkdirSync(nodePath.dirname(runtime.confirmed), { recursive: true, mode: 0o700 });
	saveChange(runtime.confirmed, { id: change.id, policy: change.policy });
}

export function commitPolicy(change: Change, runtime = hostRecovery) {
	// Publish the confirmation before trying to stop either unit. A queued unit then does no work.
	saveConfirmed(runtime, change);
	clearBootGuard(runtime);
	try {
		runtime.execute(systemctl, ["stop", `${rollback}.timer`]);
		try {
			runtime.execute(systemctl, ["stop", `${rollback}.service`]);
		} catch (error) {
			if (runtime.unitState(`${rollback}.service`, "LoadState") !== "not-found") {
				throw error;
			}
		}
	} catch (error) {
		console.error(error instanceof Error ? error.message : "Could not stop the recovery units.");
		return;
	}
	finishRecovery(runtime);
}

export function confirm(rules: Rule[], runtime = hostRecovery, policy?: unknown) {
	const change = readChange(runtime.pending);
	if (
		change?.changedAt === undefined ||
		JSON.stringify(rulesFor(change.policy)) !== JSON.stringify(rules)
	) {
		throw new Error("There is no matching firewall change to confirm. Run --check or --apply.");
	}
	requireFreshSshConnection(change.changedAt, () => runtime.sshConnection(rules));
	verifyPolicy(rules, runtime, policy ?? change.policy);
	if (runtime.unitState(`${rollback}.timer`, "SubState") !== "waiting") {
		throw new Error("Cannot confirm the firewall change after the recovery timer expires.");
	}
	commitPolicy(change, runtime);
	console.log("UFW matches the host policy. The new SSH connection confirmed the change.");
}

export function renderPolicyMetrics(reasons: DriftReason[], seconds: number): string {
	const uniqueReasons = [...new Set(reasons)].toSorted((left, right) => left.localeCompare(right));
	return [
		"# HELP host_firewall_policy_ok Whether the host firewall matches its policy.",
		"# TYPE host_firewall_policy_ok gauge",
		`host_firewall_policy_ok ${uniqueReasons.length === 0 ? 1 : 0}`,
		"# HELP host_firewall_policy_drift The reason the host firewall check failed.",
		"# TYPE host_firewall_policy_drift gauge",
		...uniqueReasons.map((reason) => `host_firewall_policy_drift{reason="${reason}"} 1`),
		"# HELP host_firewall_policy_check_timestamp_seconds Unix time of the last firewall check.",
		"# TYPE host_firewall_policy_check_timestamp_seconds gauge",
		`host_firewall_policy_check_timestamp_seconds ${seconds}`,
		"",
	].join("\n");
}

function readConfig(config: string): unknown {
	const contents = readFileSync(config, "utf8");
	let data: unknown;
	try {
		data = JSON.parse(contents);
	} catch (error) {
		throw new Error("Invalid firewall configuration JSON.", { cause: error });
	}
	return data;
}

function reportPolicyStatus(config: string, metrics: string) {
	if (!metrics.startsWith("/") || !metrics.endsWith(".prom")) {
		throw new Error("Use an absolute .prom path for the textfile collector.");
	}
	let problems: Problem[];
	try {
		const policy = readConfig(config);
		problems = [...declarationDrift(policy), ...drift(rulesFor(policy), false, policy)];
	} catch (error) {
		problems = [
			{
				reason: "check_error",
				message: error instanceof Error ? error.message : "Could not check the firewall.",
			},
		];
	}
	for (const { message } of problems) {
		console.error(message);
	}
	const candidate = `${metrics}.${randomUUID()}`;
	try {
		writeFileSync(
			candidate,
			renderPolicyMetrics(
				problems.map(({ reason }) => reason),
				Math.floor(Date.now() / 1000),
			),
			{ flag: "wx", mode: 0o644 },
		);
		chmodSync(candidate, 0o644);
		renameSync(candidate, metrics);
	} finally {
		rmSync(candidate, { force: true });
	}
}

function main() {
	if (process.platform !== "linux" || process.getuid?.() !== 0) {
		throw new Error("Run as root on the Linux host.");
	}
	if (process.argv.length === 3 && process.argv[2] === "--restore-ufw") {
		restoreUfw();
		return;
	}
	const { values, positionals } = parseArgs({
		options: {
			check: { type: "boolean" },
			apply: { type: "boolean" },
			confirm: { type: "boolean" },
			report: { type: "string" },
		},
		allowPositionals: true,
	});
	const [config] = positionals;
	if (
		config === undefined ||
		positionals.length !== 1 ||
		[values.check, values.apply, values.confirm, values.report !== undefined].filter(Boolean)
			.length !== 1
	) {
		throw new Error(
			"Usage: sudo node scripts/host-firewall.ts (--check|--apply|--confirm|--report METRICS.prom) CONFIG.json",
		);
	}
	if (values.report !== undefined) {
		reportPolicyStatus(config, values.report);
		return;
	}
	const policy = readConfig(config);
	const rules = rulesFor(policy);
	if (values.check === true) {
		const problems = [...declarationDrift(policy), ...drift(rules, false, policy)];
		if (problems.length > 0) {
			throw new Error(problems.map(({ message }) => message).join("\n"));
		}
		console.log("UFW matches the host policy.");
	} else if (values.apply === true) {
		apply(policy, rules);
	} else {
		confirm(rules, hostRecovery, policy);
	}
}

if (typeof import.meta.main !== "boolean") {
	throw new Error("Use Node.js 24.2 or later.");
}

if (import.meta.main) {
	try {
		// Check and report do not change the firewall.
		if (
			["--apply", "--confirm", "--restore-ufw"].some((mode) => process.argv.includes(mode)) &&
			process.env.HEPHAESTUS_FIREWALL_LOCKED !== "1"
		) {
			const result = spawnSync(
				"/usr/bin/flock",
				[
					"--nonblock",
					"--conflict-exit-code",
					"75",
					lock,
					process.execPath,
					...process.argv.slice(1),
				],
				{
					env: { ...process.env, HEPHAESTUS_FIREWALL_LOCKED: "1" },
					stdio: "inherit",
				},
			);
			if (result.error !== undefined) {
				throw result.error;
			}
			if (result.status === 75) {
				console.error("Another firewall change is running.");
			}
			process.exitCode = result.status ?? 1;
		} else {
			main();
		}
	} catch (error) {
		if (error instanceof SyntaxError) {
			console.error("Invalid firewall configuration JSON.");
		} else {
			console.error(error instanceof Error ? error.message : "Firewall operation failed.");
		}
		process.exitCode = 1;
	}
}
