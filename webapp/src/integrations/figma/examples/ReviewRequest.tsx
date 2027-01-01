import { cn } from "cn";
import { Timestamp } from "@/integrations/figma/components/Timestamp";
import { Avatar, type Participant } from "@/integrations/figma/items/board/Collaboration";
import { BranchReview, type Branch, type Surface } from "./Design";
import r from "./ReviewRequest.module.css";
import s from "@/integrations/figma/foundations/tokens.module.css";

export interface Request {
	author: Participant;
	requestedAt: Date;
	message: string;
	reviewer: Participant;
	reply?: { message: string; at: Date };
}
export function ReviewRequest({
	branch,
	request,
	register = "native",
}: Surface & { branch: Branch; request: Request }) {
	return (
		<div className={cn(s.root, r.request, register === "native" && s.panel)}>
			<div className={r.group}>
				<strong>Review request</strong>
				<div className={s.inline}>
					<Avatar person={request.author} />
					<bdi>{request.author.name}</bdi>
				</div>
				<div dir="auto">{request.message}</div>
				<Timestamp at={request.requestedAt} />
			</div>
			<div className={r.group}>
				<strong>Reviewers</strong>
				<div className={s.inline}>
					<Avatar person={request.reviewer} />
					<bdi>{request.reviewer.name}</bdi>
				</div>
				<BranchReview branch={branch} register={register} />
				{request.reply && (
					<>
						<div dir="auto">{request.reply.message}</div>
						<Timestamp at={request.reply.at} />
					</>
				)}
			</div>
		</div>
	);
}
