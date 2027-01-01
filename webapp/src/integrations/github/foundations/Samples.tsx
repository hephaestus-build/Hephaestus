import { cn } from "cn";
import type { Piece, Register } from "@/domain/integrations/contract/define-integration";
import { Link } from "@/integrations/github/components/Link";
import { board } from "./board";
import { id } from "./sources";
import g from "./Guide.module.css";
import s from "./Primer.module.css";

const pieces = new Map(board.pieces.map((piece) => [piece.id, piece]));
export function sampleFor(n: number): Piece {
	const piece = pieces.get(id(n));
	if (!piece) {
		throw new Error(`Missing GitHub example ${id(n)}`);
	}
	return piece;
}

export function Sample({
	ids,
	register = "native",
}: {
	ids: readonly number[];
	register?: Register;
}) {
	return (
		<div className={cn(s.base, g.guide, s.stack)}>
			{ids.map((n) => {
				const piece = sampleFor(n);
				return (
					<div key={piece.id} className={s.stack}>
						<div className={g.paper}>{piece.render(register)}</div>
						<div className={cn(s.group, s.muted, g.caption)}>
							<code>{piece.id}</code>
							<Link text={`Source for ${piece.label}`} href={piece.source} />
							{piece.note !== undefined && <span>{piece.note}</span>}
						</div>
					</div>
				);
			})}
		</div>
	);
}
