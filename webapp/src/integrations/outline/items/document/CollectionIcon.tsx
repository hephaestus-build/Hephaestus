import { cn } from "cn";
import type { Glyph } from "@/domain/integrations/contract/define-integration";
import { initial } from "@/integrations/outline/components/initial";
import {
	Collection,
	CollectionExpanded,
	PrivateCollection,
	AcademicCap,
	Bicycle,
	Beaker,
	BuildingBlocks,
	Bookmarked,
	Browser,
	Coins,
	Camera,
	Carrot,
	Clock,
	Cloud,
	Code,
	Database,
	Done,
	Email,
	Eye,
	Feedback,
	Flame,
	Graph,
	Globe,
	Hashtag,
	Info,
	IceCream,
	Image,
	Internet,
	Leaf,
	Library,
	LightBulb,
	Lightning,
	Math,
	Moon,
	Notepad,
	Padlock,
	Palette,
	Edit,
	Plane,
	Promote,
	Ramen,
	QuestionMark,
	ServerRack,
	Sun,
	Shapes,
	Sport,
	Smiley,
	Target,
	Team,
	Terminal,
	ThumbsUp,
	Truck,
	Tools,
	Vehicle,
	Warning,
} from "@/integrations/outline/foundations/glyphs";
import { iconSize } from "@/integrations/outline/foundations/tokens";
import styles from "@/integrations/outline/foundations/Colors.module.css";

// Registry names follow https://github.com/outline/outline/blob/797cab9c9d9536d06c08d2c34d103e1150c535ee/shared/utils/IconLibrary.tsx.
// Custom emoji require authenticated images. Unknown identifiers stay out of the label.
const named =
	// @__PURE__
	new Map<string, Glyph>([
		["academicCap", AcademicCap],
		["bicycle", Bicycle],
		["beaker", Beaker],
		["buildingBlocks", BuildingBlocks],
		["bookmark", Bookmarked],
		["browser", Browser],
		["coins", Coins],
		["camera", Camera],
		["carrot", Carrot],
		["clock", Clock],
		["cloud", Cloud],
		["code", Code],
		["database", Database],
		["done", Done],
		["email", Email],
		["eye", Eye],
		["feedback", Feedback],
		["flame", Flame],
		["graph", Graph],
		["globe", Globe],
		["hashtag", Hashtag],
		["info", Info],
		["icecream", IceCream],
		["image", Image],
		["internet", Internet],
		["leaf", Leaf],
		["library", Library],
		["lightbulb", LightBulb],
		["lightning", Lightning],
		["math", Math],
		["moon", Moon],
		["notepad", Notepad],
		["padlock", Padlock],
		["palette", Palette],
		["pencil", Edit],
		["plane", Plane],
		["promote", Promote],
		["ramen", Ramen],
		["question", QuestionMark],
		["server", ServerRack],
		["sun", Sun],
		["shapes", Shapes],
		["sport", Sport],
		["smiley", Smiley],
		["target", Target],
		["team", Team],
		["terminal", Terminal],
		["thumbsup", ThumbsUp],
		["truck", Truck],
		["tools", Tools],
		["vehicle", Vehicle],
		["warning", Warning],
	]);
const emoji =
	/^(?:\p{Regional_Indicator}{2}|[0-9#*]\uFE0F?\u20E3|\p{Extended_Pictographic}[\uFE0F\p{Emoji_Modifier}]?(?:\u200D\p{Extended_Pictographic}[\uFE0F\p{Emoji_Modifier}]?)*)$/u;

export function collectionIconNames() {
	return [...named.keys()];
}

export interface OutlineCollectionIconProps {
	icon?: string | null;
	color?: string | null;
	name?: string | null;
	expanded?: boolean;
	private?: boolean;
	className?: string;
}

function collectionSymbol({
	icon,
	name,
	private: isPrivate = false,
	expanded = false,
}: OutlineCollectionIconProps) {
	if (icon === "letter" && name != null) {
		const letter = initial(name);
		if (letter !== undefined) {
			return <strong>{letter}</strong>;
		}
	}
	if (icon != null && emoji.test(icon)) {
		return <span className={styles.emoji}>{icon}</span>;
	}
	let Icon = Collection;
	if (icon == null || icon === "" || icon === "collection") {
		if (isPrivate) {
			Icon = PrivateCollection;
		} else if (expanded) {
			Icon = CollectionExpanded;
		}
	} else {
		Icon = named.get(icon) ?? Collection;
	}
	return <Icon size={iconSize.regular} className={styles.bookGlyph} />;
}

export function OutlineCollectionIcon({ color, className, ...props }: OutlineCollectionIconProps) {
	const tint = color != null && /^#[\da-f]{6}$/iu.test(color) ? color : undefined;
	return (
		<span
			aria-hidden
			className={cn(styles.book, className ?? styles.bookSize)}
			style={{ "--book-tint": tint }}
		>
			{collectionSymbol(props)}
		</span>
	);
}
