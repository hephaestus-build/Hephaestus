import { defineRule, type ESTree } from "@oxlint/plugins";
import { decodeHTMLStrict } from "entities";

import { memberName, propertyName } from "../property.ts";
import { constValue, variableOf } from "./no-ichnaea-statistics.ts";
import { insideCode, isTextName, isToastCall, literalText } from "./ui-text-voice.ts";

const provider = /\b(?:Git[Hh]ub|Git[Ll]ab|Slack|Outline|Figma|FigJam)\b/u;
const providerKey = /^(?:GITHUB|GITLAB|SLACK|OUTLINE|FIGMA|FIGJAM)$/u;
const request = /\b(?:pull|merge)\s+requests?\b/iu;
const abbreviation = /\b(?:PR|MR)s?\b/u;
// Threads also belong to Hephaestus conversations. Other generic words count only as work labels.
const workLabel =
	/^(?:(?:open|closed|new|merged|draft|linked|no|\d+)\s+)*(?:issues?|repos?|repositor(?:y|ies)|commits?|branch(?:es)?|chat threads?|boards?|channels?|documents?)$/iu;
const iconModule =
	/^(?:@primer\/octicons(?:-react)?|@gitlab\/(?:svgs|ui))(?:\/|$)|\/(?:icons\/brand|(?:integration-)?provider-icons|gitlab-icons)$/u;
const icon =
	/^(?:(?:mark|logo|si|fa|icon|brand)?(?:github|gitlab|slack|outline|figma|figjam)(?:\w*(?:mark|logo|icon))?|git(?:pullrequest|merge)\w*|issue(?:opened|closed)icon)$/iu;
const color =
	/(?:\b(?:bg|text|border|fill|stroke|ring|from|via|to)-|--(?:color-)?)(?:provider|github|gitlab|slack|outline|figma|figjam)-|--(?:gh|gl|ol)-|--(?:fg|bg|border)Color-(?:open|closed|done)\b/iu;
const brandInk =
	/#(?:1a7f37|238636|8250df|8957e5|fc6d26|e24329|108548|dd2b0e|1f75cb|4a154b|36c5f0|2eb67d|ecb22e|e01e5a|f24e1e|a259ff|0d99ff)\b/iu;
const host =
	/\/\/(?:[\w.-]+\.)?(?:github\.com|githubusercontent\.com|gitlab\.com|slack\.com|getoutline\.com|figma\.com)(?=[/?#]|$)/iu;
const workPath =
	/\/(?:-\/(?:merge_requests|issues|pipelines|commit|blob)|pull|issues|commit|archives)\/(?:\d|[A-Fa-f\d]{7}|[CGD][A-Z\d]+|\s|$)/u;
const login =
	/^(?:login|(?:account|actor|author|github|gitlab|member|owner|person|provider|user)Login)$/u;
const loginText = /^@[\w-]+$/u;
const repository =
	/^(?:repo(?:sitory)?(?:Path|FullName|NameWithOwner)?|nameWithOwner|pathWithNamespace|projectPath)$/u;
const workNumber =
	/^(?:n|number|iid|[a-z]\w*(?:Number|Iid)|(?:issue|pr|mr|pullRequest|mergeRequest)Id)$/u;
const numberText = /(?:^|[\w.-]|(?:issue|PR|MR|request|work)\s+)[#!]\d+\b/iu;
const repositoryText = /^[a-z\d][\w-]*\/[a-z\d][\w-]*$/u;
const settings =
	/(?:settings|setup|installations?|integration|connections|preferences|create-workspace|workspaces\/new|login-providers)/iu;
const setupTopic =
	/\b(?:install\w*|app|webhooks?|tokens?|API key|(?:re|dis)?connect\w*|sign[ -]in|permissions?|setup)\b/iu;

function unwrap(node: ESTree.Node): ESTree.Node {
	if (
		node.type === "ChainExpression" ||
		node.type === "TSAsExpression" ||
		node.type === "TSSatisfiesExpression" ||
		node.type === "TSNonNullExpression"
	) {
		return unwrap(node.expression);
	}
	return node;
}

function nameOf(node: ESTree.Node): string {
	const value = unwrap(node);
	if (value.type === "MemberExpression") {
		return memberName(value) ?? "";
	}
	return value.type === "Identifier" ? value.name : "";
}

function providerChoice(subject: ESTree.Node, choice: ESTree.Node) {
	const value = unwrap(choice);
	if (value.type === "MemberExpression" || value.type === "Identifier") {
		return providerKey.test(nameOf(value));
	}
	const [key] = literalText(value);
	if (key === undefined) {
		return false;
	}
	// Lower-case "outline" also names a button variant. A route or a tab can be called "slack".
	const target = unwrap(subject);
	const field =
		target.type === "CallExpression" && target.callee.type === "MemberExpression"
			? target.callee.object
			: target;
	const name = nameOf(field);
	return (
		providerKey.test(key) ||
		(/^(?:provider|workProvider|scmProvider)(?:Type|Key)?$/u.test(name) &&
			/^[a-z][\w-]*$/iu.test(key)) ||
		(/^(?:kind|tool)$/iu.test(name) && providerKey.test(key.toUpperCase()))
	);
}

function textSlot(name: string) {
	return (
		isTextName(name) ||
		/^(?:text|aria-valuetext|aria-roledescription|data-agent-confirm|tab|displayName)$/u.test(name)
	);
}

// Follow only expressions whose value is displayed. A condition, key, callback argument or URL is not the text.
function displayed(node: ESTree.Node): boolean {
	const { parent } = node;
	if (parent == null) {
		return false;
	}

	if (parent.type === "JSXExpressionContainer") {
		return parent.parent.type !== "JSXAttribute" || displayed(parent);
	}
	if (parent.type === "JSXAttribute") {
		return parent.name.type === "JSXIdentifier" && textSlot(parent.name.name);
	}
	if (parent.type === "Property") {
		return (
			parent.parent.type === "ObjectExpression" &&
			node === parent.value &&
			textSlot(propertyName(parent) ?? "")
		);
	}
	if (parent.type === "VariableDeclarator") {
		return node === parent.init && textSlot(nameOf(parent.id));
	}
	if (parent.type === "ConditionalExpression") {
		return parent.test !== node && displayed(parent);
	}
	if (parent.type === "LogicalExpression") {
		return (parent.operator !== "&&" || node === parent.right) && displayed(parent);
	}
	if (parent.type === "BinaryExpression") {
		return parent.operator === "+" && displayed(parent);
	}
	if (
		parent.type === "TemplateLiteral" ||
		parent.type === "TSAsExpression" ||
		parent.type === "TSSatisfiesExpression" ||
		parent.type === "TSNonNullExpression" ||
		parent.type === "ChainExpression"
	) {
		return displayed(parent);
	}
	if (parent.type === "ArrowFunctionExpression") {
		return parent.body === node && displayed(parent);
	}
	if (parent.type === "CallExpression") {
		return (
			(parent.arguments[0] === node &&
				(isToastCall(parent.callee) ||
					/^(?:pageHead|pageTitle|workspaceAdminHead)$/u.test(nameOf(parent.callee)))) ||
			(parent.callee.type === "Identifier" && parent.callee.name === "sentence")
		);
	}
	return false;
}

function visibleNoun(text: string, setupFile: string) {
	const brand = provider.exec(text)?.[0];
	if (setupFile !== "" && brand !== undefined && setupTopic.test(text)) {
		return false;
	}
	if (request.test(text) || abbreviation.test(text) || providerKey.test(text)) {
		return true;
	}
	// A settings page can name the tool it configures and explain the permissions it needs.
	if (workLabel.test(text)) {
		return !/(?:github|gitlab|slack|outline|figma)/u.test(setupFile);
	}
	return brand !== undefined && !setupFile.includes(brand.toLowerCase());
}

function rawReference(node: ESTree.Node) {
	const name = nameOf(node);
	if (login.test(name)) {
		return "login";
	}
	return repository.test(name) ||
		(node.type === "MemberExpression" &&
			name === "path" &&
			/^(?:reference|place|project|item)$/u.test(nameOf(node.object))) ||
		(node.type === "MemberExpression" &&
			/^(?:name|path|fullPath|fullName)$/u.test(name) &&
			/^(?:repo|repository)$/u.test(nameOf(node.object)))
		? "repository"
		: undefined;
}

function hasNumber(prefix: string, value: ESTree.Node) {
	return (
		/[#!]$/u.test(prefix) &&
		(workNumber.test(nameOf(value)) ||
			(value.type === "Literal" && typeof value.value === "number"))
	);
}

export const providerVocabulary = defineRule({
	meta: {
		type: "problem",
		docs: {
			description: "Use the provider library for work references and provider presentation.",
		},
		schema: [],
		messages: {
			noun: "Use the provider grammar for provider names and work nouns. Use ItemReference for a specific item.",
			icon: "Take the mark or work icon from the provider adapter in integrations.",
			color: "Use the provider component that owns this color and its dark theme.",
			branch:
				"Move this provider decision into integrations. Use the grammar or setup metadata here.",
			link: "Use the destination supplied by the provider reference. Do not construct a provider URL.",
			number: "Use ItemReference or refText for the work number and its provider prefix.",
			login:
				"Use ItemReference or refText for this person. Keep the login for routing and lookups.",
			repository: "Use ItemReference or refText for this repository or project path.",
		},
	},
	create(context) {
		const file = context.filename.replaceAll("\\", "/").split("/src/").at(-1) ?? "";
		const setupFile = settings.test(file) ? file.toLowerCase() : "";

		function checkText(node: ESTree.Node, text: string) {
			if (color.test(text) || brandInk.test(text)) {
				context.report({ node, messageId: "color" });
				return;
			}
			const { parent } = node;
			const placeholder =
				parent?.type === "JSXAttribute" &&
				parent.name.type === "JSXIdentifier" &&
				parent.name.name === "placeholder";
			if (host.test(text) || (workPath.test(text) && !text.startsWith("/api/"))) {
				const example =
					setupFile !== "" &&
					(placeholder ||
						(parent?.type === "VariableDeclarator" && /^https?:\/\/[\w.-]+\/?$/u.test(text)));
				if (!example && !insideCode(node)) {
					context.report({ node, messageId: "link" });
				}
				return;
			}
			const value = text.trim();
			const isNumber = numberText.test(value);
			const isRepository = !placeholder && repositoryText.test(value);
			const isLogin = loginText.test(value);
			if (!isNumber && !isRepository && !isLogin && !visibleNoun(value, setupFile)) {
				return;
			}
			// A dictionary or formatter can supply UI prose without using a named text prop.
			const copy =
				(request.test(text) || provider.test(text)) &&
				(parent?.type === "ReturnStatement" ||
					parent?.type === "ArrowFunctionExpression" ||
					parent?.type === "VariableDeclarator" ||
					(parent?.type === "Property" &&
						parent.value === node &&
						!/^(?:key|id|value|provider|type|kind|slug)$/u.test(propertyName(parent) ?? "")));
			if ((node.type === "JSXText" || displayed(node) || copy) && !insideCode(node)) {
				if (isLogin) {
					context.report({ node, messageId: "login" });
				} else if (isRepository) {
					context.report({ node, messageId: "repository" });
				} else {
					context.report({ node, messageId: isNumber ? "number" : "noun" });
				}
			}
		}

		function checkReference(node: ESTree.Node) {
			if (!displayed(node)) {
				return;
			}
			const value = node.type === "Identifier" ? constValue(context, node) : undefined;
			const messageId = rawReference(value ? unwrap(value) : node);
			if (messageId !== undefined && !(value && displayed(value))) {
				context.report({ node, messageId });
			}
		}

		return {
			ImportDeclaration(node) {
				if (node.importKind === "type" || node.source.value.includes("/integrations/")) {
					return;
				}
				if (
					node.specifiers.some(
						(specifier) =>
							(specifier.type !== "ImportSpecifier" || specifier.importKind !== "type") &&
							(iconModule.test(node.source.value) ||
								(specifier.type === "ImportSpecifier" && icon.test(nameOf(specifier.imported)))),
					)
				) {
					context.report({ node: node.source, messageId: "icon" });
				}
			},
			JSXOpeningElement(node) {
				const { name } = node;
				if (name.type === "JSXMemberExpression" && icon.test(name.property.name)) {
					context.report({ node: node.name, messageId: "icon" });
				}
				if (name.type === "JSXIdentifier" && icon.test(name.name)) {
					const binding = variableOf(context, name)?.defs[0];
					if (
						binding?.type !== "ImportBinding" &&
						!(
							binding?.node.type === "VariableDeclarator" &&
							binding.node.init &&
							nameOf(binding.node.init) === "mark"
						)
					) {
						context.report({ node: name, messageId: "icon" });
					}
				}
			},
			JSXText(node) {
				if (insideCode(node)) {
					return;
				}
				const text = decodeHTMLStrict(node.value);
				checkText(node, text);
				const { parent } = node;
				if (
					/[#!]$/u.test(text) &&
					(parent.type === "JSXElement" || parent.type === "JSXFragment")
				) {
					const next = parent.children[parent.children.indexOf(node) + 1];
					if (next?.type === "JSXExpressionContainer" && hasNumber(text, next.expression)) {
						context.report({ node: next, messageId: "number" });
					}
				}
			},
			Literal(node) {
				if (typeof node.value === "string") {
					if (
						node.parent.type === "BinaryExpression" &&
						node.parent.operator === "+" &&
						node.parent.left.type === "Literal" &&
						node.parent.right.type === "Literal"
					) {
						return;
					}
					checkText(
						node,
						node.parent.type === "JSXAttribute" ? decodeHTMLStrict(node.value) : node.value,
					);
				}
			},
			TemplateLiteral(node) {
				const parts = literalText(node);
				for (const [index, value] of node.expressions.entries()) {
					const text = parts[index] ?? "";
					if (hasNumber(text, value)) {
						context.report({ node, messageId: "number" });
						return;
					}
					if (text.endsWith("@") && rawReference(value) === "login" && !displayed(node)) {
						context.report({ node: value, messageId: "login" });
					}
				}
				checkText(node, parts.join(" "));
			},
			BinaryExpression(node) {
				if (node.operator === "+") {
					if (literalText(node.left).some((text) => hasNumber(text, node.right))) {
						context.report({ node, messageId: "number" });
					} else if (node.left.type === "Literal" && node.right.type === "Literal") {
						for (const text of literalText(node)) {
							checkText(node, text);
						}
					}
				} else if (
					["==", "===", "!=", "!=="].includes(node.operator) &&
					(providerChoice(node.left, node.right) || providerChoice(node.right, node.left))
				) {
					context.report({ node, messageId: "branch" });
				}
			},
			SwitchStatement(node) {
				if (
					node.cases.some(({ test }) => test !== null && providerChoice(node.discriminant, test))
				) {
					context.report({ node: node.discriminant, messageId: "branch" });
				}
			},
			CallExpression(node) {
				const {
					callee,
					arguments: [subject],
				} = node;
				if (
					!subject ||
					callee.type !== "MemberExpression" ||
					!["has", "includes"].includes(nameOf(callee))
				) {
					return;
				}
				const source = unwrap(callee.object);
				const collection =
					source.type === "Identifier" ? unwrap(constValue(context, source) ?? source) : source;
				const values = collection.type === "NewExpression" ? collection.arguments[0] : collection;
				if (
					values?.type === "ArrayExpression" &&
					values.elements.some((value) => value !== null && providerChoice(subject, value))
				) {
					context.report({ node, messageId: "branch" });
				}
			},
			Identifier: checkReference,
			MemberExpression(node) {
				if (
					node.computed &&
					/provider(?:Type|Key)?$/iu.test(nameOf(node.property)) &&
					/(?:icons?|labels?|marks?|names?|colors?|terms|nouns?|slugs?|setup)$/iu.test(
						nameOf(node.object),
					)
				) {
					context.report({ node, messageId: "branch" });
				}
				checkReference(node);
			},
		};
	},
});
