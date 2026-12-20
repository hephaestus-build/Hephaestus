import { readFileSync } from "node:fs";

/** The one home of the upgrade floor. The migrate run refuses a database from before this release. */
export const UPGRADE_FLOOR_SOURCE =
	"server/application/src/main/java/de/tum/cit/aet/hephaestus/platform/persistence/UpgradeFloor.java";

const RESOURCES = "server/application/src/main/resources/";

export interface UpgradeFloor {
	/** The release tag, such as `v1.0.0-rc.26`. */
	readonly release: string;
	/** The repository path of the floor release's newest changelog. */
	readonly file: string;
}

export function parseUpgradeFloor(java: string): UpgradeFloor {
	const constant = (name: string): string => {
		const value = new RegExp(`static final String ${name} = "(?<value>[^"]+)";`, "u").exec(java)
			?.groups?.value;
		if (value === undefined) {
			throw new Error(`${UPGRADE_FLOOR_SOURCE} has no String constant ${name}`);
		}
		return value;
	};
	return { release: `v${constant("RELEASE")}`, file: `${RESOURCES}${constant("FILE")}` };
}

/** The upgrade floor of the working tree. */
export function upgradeFloor(): UpgradeFloor {
	return parseUpgradeFloor(
		readFileSync(new URL(`../../${UPGRADE_FLOOR_SOURCE}`, import.meta.url), "utf8"),
	);
}

/**
 * A database on `release` must hold the floor's changelog, or the migrate run refuses every database on that release.
 * `released` lists the changelog files of `release`.
 */
export function upgradeFloorProblems(
	floor: UpgradeFloor,
	release: string,
	released: ReadonlySet<string>,
): string[] {
	return released.has(floor.file)
		? []
		: [
				`The upgrade floor ${floor.release} names ${floor.file}, which ${release} does not have. Set ${UPGRADE_FLOOR_SOURCE} to a published release.`,
			];
}
