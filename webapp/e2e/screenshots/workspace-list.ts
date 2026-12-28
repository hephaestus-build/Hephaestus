import {
	daysAgo,
	harbourCourse,
	seminarCourse,
	story,
	studioCourse,
	WORKSPACE,
} from "#screenshot-story";
import { workspaceListItem } from "@/mocks/fixtures/workspaces";

const workspace = workspaceListItem(WORKSPACE, {
	accountLogin: "orbit-labs",
	createdAt: new Date(daysAgo(120)),
	displayName: story.workspaces.orbit.name,
	practicesEnabled: true,
	workspaceAddress: `https://hephaestus.example/w/${WORKSPACE}`,
});
export const focusedCourses = [studioCourse, seminarCourse];

export const previewWorkspaces = [
	workspace,
	workspaceListItem(harbourCourse.slug, { displayName: harbourCourse.name, id: 2 }),
	...focusedCourses.map((course, index) =>
		workspaceListItem(course.slug, {
			displayName: course.name,
			id: 40 + index,
			providerType: undefined,
			practicesEnabled: true,
		}),
	),
];
