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
	workspaceListItem(harbourCourse.slug, { displayName: harbourCourse.name, id: 39 }),
	...focusedCourses.map((course, index) =>
		workspaceListItem(course.slug, {
			displayName: course.name,
			id: course.slug === "seminar" ? 2 : 40 + index,
			accountLogin: course.slug === "seminar" ? "thesis-seminar" : course.slug,
			workspaceAddress: `https://hephaestus.example/w/${course.slug}`,
			providerType: undefined,
			practicesEnabled: true,
		}),
	),
];
