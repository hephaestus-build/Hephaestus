export const app =
	"https://github.com/outline/outline/blob/797cab9c9d9536d06c08d2c34d103e1150c535ee/";
export const component = (name: string) => `${app}app/components/${name}.tsx`;
export const scene = (name: string) => `${app}app/scenes/Document/components/${name}.tsx`;
const guide = (slug: string) => `https://docs.getoutline.com/s/guide/doc/${slug}`;
export const sources = {
	brand:
		"https://github.com/outline/website/blob/a19260eecb45d4206f837f7546ae646a22f6f892/components/Logo.tsx",
	book: guide("collections-l9o3LD22sV"),
	role: guide("users-roles-cwCxXP8R3V"),
	kind: guide("terminology-fKoXA2YGzH"),
	template: guide("templates-GP6DXgRtxl"),
	comments: guide("commenting-z7eSWvI5TI"),
	history: guide("revision-history-AiL6p22Ssq"),
	sharing: guide("sharing-LG2sGOLIpl"),
	format: guide("formatting-kn6wBtxlQ1"),
	toggle: guide("toggles-LNZgXe0o2b"),
	events: scene("History/EventListItem"),
	revisions: scene("History/RevisionListItem"),
	notices: scene("Notices"),
	page: scene("DocumentTitle"),
	document: `${app}server/presenters/document.ts`,
	actions: `${app}app/actions/definitions/documents.tsx`,
	metadata: component("DocumentMeta"),
	notification: `${app}app/models/Notification.ts`,
	style: `${app}shared/editor/components/Styles.ts`,
	theme: `${app}shared/styles/theme.ts`,
	icons:
		"https://github.com/outline/outline-icons/tree/c68a99fff3e2c08fd753e8e94af72de136177c19/src/components",
	routes: `${app}app/utils/routeHelpers.ts`,
	insert: `${app}app/editor/menus/block.tsx`,
};
