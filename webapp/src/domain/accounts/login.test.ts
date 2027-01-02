import { expect, it } from "vitest";
import { LoginProviderProviderTypeSchema } from "@/api/schemas.gen";
import { loginProvider, loginProviderChoices, initialLoginProvider } from "./login";

it("offers the supported registrations and keeps managed accounts identifiable on edit", () => {
	expect(
		loginProviderChoices()
			.map(({ value }) => value)
			.sort(),
	).toStrictEqual([...LoginProviderProviderTypeSchema.enum].sort());
	expect(initialLoginProvider()).toBe("GITLAB");
	expect(loginProvider("figma")).toMatchObject({ managed: true, pairingPriority: 1 });
});

it("recognizes sign-in methods without a work integration", () => {
	expect(loginProvider("oidc")).toMatchObject({
		recognized: true,
		name: "Single sign-on",
		issuer: true,
		scopes: "openid profile email",
	});
	expect(loginProvider("DEV")).toMatchObject({ recognized: true, name: "Dev sign-in" });
});

it.each([
	["GITHUB", "GitHub"],
	["GITLAB", "GitLab"],
	["SLACK", "Slack"],
	["outline", "Outline"],
	["FIGMA", "Figma"],
])("names and marks %s", (type, name) => {
	const registration = loginProvider(type);
	expect(registration.name).toBe(name);
	expect(registration.mark).toBeDefined();
});

it.each([undefined, null, "", "constructor", "BITBUCKET"])(
	"keeps an unknown registration neutral (%s)",
	(type) => {
		expect(loginProvider(type)).toMatchObject({
			recognized: false,
			name: "Another provider",
			mark: undefined,
		});
	},
);
