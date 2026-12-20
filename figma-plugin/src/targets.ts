// The manifests of one build target. The target names the one Hephaestus instance that the plugin and the widget
// talk to, and both manifests allow only that origin. build.ts passes in manifest.json and widget.manifest.json.

interface PluginManifest {
	readonly name: string;
	readonly networkAccess: {
		readonly allowedDomains: readonly string[];
		readonly reasoning: string;
	};
}

/**
 * The origin of the instance. `localPort` is read only for the local target.
 * Figma accepts a localhost origin only as a development domain. The local server serves the /pair page only after
 * `vp run build:webapp`; the Vite dev server answers no request from the panel's `null` origin.
 */
export async function originOf(
	instance: string,
	manifest: PluginManifest,
	localPort: () => Promise<string>,
): Promise<string> {
	switch (instance) {
		case "production": {
			const [domain] = manifest.networkAccess.allowedDomains;
			if (domain === undefined) {
				throw new Error("The manifest allows no production origin.");
			}
			return domain;
		}
		case "staging": {
			return "https://staging.hephaestus.build";
		}
		case "local": {
			return `http://localhost:${await localPort()}`;
		}
		default: {
			throw new Error(`Build for production, staging or local, not "${instance}".`);
		}
	}
}

/** The plugin's and the widget's manifest for the instance at `origin`. */
export function targetManifests<P extends PluginManifest, W extends object>(
	manifest: P,
	widgetManifest: W,
	instance: string,
	origin: string,
) {
	const { reasoning } = manifest.networkAccess;
	const plugin = {
		...manifest,
		name: instance === "production" ? manifest.name : `${manifest.name} (${instance})`,
		networkAccess:
			instance === "local"
				? { allowedDomains: ["none"], devAllowedDomains: [origin], reasoning }
				: { allowedDomains: [origin], reasoning },
	};
	// The widget has its own ID from Figma: Figma refuses a plugin ID for a widget. It talks to the same one origin.
	const widget = { ...widgetManifest, name: plugin.name, networkAccess: plugin.networkAccess };
	return { plugin, widget };
}
