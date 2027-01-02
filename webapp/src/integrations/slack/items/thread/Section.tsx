import { cn } from "cn";
import { RichText, type Body } from "./Message";
import b from "@/integrations/slack/foundations/blocks.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

export interface FieldValue {
	label: string;
	value: Body;
}
export function Section({
	text,
	fields,
	accessory,
}: {
	text: Body;
	fields?: readonly FieldValue[];
	accessory?: { src: string; alt: string };
}) {
	return (
		<div className={cn(s.root, b.section)}>
			<div className={s.grow}>
				<div dir="auto">
					<RichText text={text} />
				</div>
				{fields !== undefined && fields.length > 0 && (
					<dl className={b.fields}>
						{fields.map(({ label, value }) => (
							<div key={label}>
								<dt>
									<b>{label}</b>
								</dt>
								<dd>
									<RichText text={value} />
								</dd>
							</div>
						))}
					</dl>
				)}
			</div>
			{accessory && (
				<img
					className={b.accessory}
					alt={accessory.alt}
					src={accessory.src}
					referrerPolicy="no-referrer"
				/>
			)}
		</div>
	);
}
