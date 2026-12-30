import type { World, WorldViewer } from "./world-types";

/** Who can read the world. A member and an admin read the same work: `readable` says what they may open. */
export function viewersOf(world: World): Record<"member", WorldViewer> {
	return {
		member: { kind: "MEMBER", personId: world.cast.mondayReader },
	};
}

/** The world of another viewer: "you" is another person. */
export function seenBy(world: World, viewer: WorldViewer): World {
	return { ...world, viewer };
}
