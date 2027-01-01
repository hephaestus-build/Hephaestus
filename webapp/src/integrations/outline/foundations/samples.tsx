import type { ReactNode } from "react";
import { Avatar } from "@/integrations/outline/components/Avatar";
import { AvatarStack } from "@/integrations/outline/components/AvatarStack";
import { Badge } from "@/integrations/outline/components/Badge";
import { Button } from "@/integrations/outline/components/Button";
import { Code } from "@/integrations/outline/components/Code";
import { ColorPalette } from "@/integrations/outline/components/ColorPalette";
import { Counter } from "@/integrations/outline/components/Counter";
import { EditorHeading } from "@/integrations/outline/components/EditorHeading";
import { Highlight } from "@/integrations/outline/components/Highlight";
import { KeyboardShortcut } from "@/integrations/outline/components/KeyboardShortcut";
import { Kind } from "@/integrations/outline/components/Kind";
import { LiveSelection } from "@/integrations/outline/components/LiveSelection";
import { Mark } from "@/integrations/outline/components/Mark";
import { Placeholder } from "@/integrations/outline/components/Placeholder";
import { PlaceholderText } from "@/integrations/outline/components/PlaceholderText";
import { Presence } from "@/integrations/outline/components/Presence";
import { Progress } from "@/integrations/outline/components/Progress";
import { Rule } from "@/integrations/outline/components/Rule";
import { SearchHighlight } from "@/integrations/outline/components/SearchHighlight";
import { Surface } from "@/integrations/outline/components/Surface";
import { Switch } from "@/integrations/outline/components/Switch";
import { Text } from "@/integrations/outline/components/Text";
import { TextColor } from "@/integrations/outline/components/TextColor";
import { Timestamp } from "@/integrations/outline/components/Timestamp";
import {
	PageIcon,
	DocumentMention,
	WorkspaceSidebar,
	CollectionHeading,
	CollectionTree,
	Backlinks,
} from "@/integrations/outline/examples/CollectionTree";
import { DocumentLibrary } from "@/integrations/outline/examples/DocumentLibrary";
import { DocumentPath } from "@/integrations/outline/examples/DocumentPath";
import { MobileComments } from "@/integrations/outline/examples/MobileComments";
import { PinnedDocuments } from "@/integrations/outline/examples/PinnedDocuments";
import { TeamLogo } from "@/integrations/outline/examples/TeamLogo";
import { Workspace } from "@/integrations/outline/examples/Workspace";
import { CodeBlock } from "@/integrations/outline/items/document/CodeBlock";
import { OutlineCollectionIcon } from "@/integrations/outline/items/document/CollectionIcon";
import { CommentDrawer } from "@/integrations/outline/items/document/CommentDrawer";
import { CommentedPage } from "@/integrations/outline/items/document/CommentedPage";
import {
	CommentThread,
	Comments,
	CommentDraft,
	ThreadMenu,
	Reactions,
	Notification,
} from "@/integrations/outline/items/document/CommentThread";
import { CompareVersions } from "@/integrations/outline/items/document/CompareVersions";
import { Mention, Contributors } from "@/integrations/outline/items/document/Contributors";
import { DocumentLink } from "@/integrations/outline/items/document/DocumentLink";
import { DocumentPage, Contents } from "@/integrations/outline/items/document/DocumentPage";
import { DocumentPreview } from "@/integrations/outline/items/document/DocumentPreview";
import {
	DocumentStatus,
	TaskCount,
	DocumentRow,
	DocumentCard,
	DocumentNotice,
	DocumentMeta,
	Byline,
} from "@/integrations/outline/items/document/DocumentRow";
import { DocumentStats } from "@/integrations/outline/items/document/DocumentStats";
import {
	Template,
	Notice,
	TodoList,
	ToggleBlock,
	FileAttachment,
	DataTable,
} from "@/integrations/outline/items/document/EditorBlocks";
import {
	FindDocument,
	RevisionCommands,
	DocumentCommands,
	PageTools,
	CommandMenu,
	Formatting,
	TemplatePicker,
	NoticeMenu,
	Toast,
	Offline,
} from "@/integrations/outline/items/document/EditorChrome";
import { Insights } from "@/integrations/outline/items/document/Insights";
import { ListState } from "@/integrations/outline/items/document/ListState";
import {
	DocumentExcerpt,
	NativePreview,
	NativeEvidence,
	Passage,
	ReferencePage,
} from "@/integrations/outline/items/document/Preview";
import { PublicAccess } from "@/integrations/outline/items/document/PublicAccess";
import { ReadingTime } from "@/integrations/outline/items/document/ReadingTime";
import {
	RevisionHistory,
	HistoryLine,
	RevisionDiff,
	RecordedEvent,
	ChangePosition,
} from "@/integrations/outline/items/document/RevisionHistory";
import { ShareSettings } from "@/integrations/outline/items/document/ShareSettings";
import { Sharing } from "@/integrations/outline/items/document/Sharing";
import { TableTools } from "@/integrations/outline/items/document/TableTools";
import { UnreadBadge } from "@/integrations/outline/items/document/UnreadBadge";
import { Brand } from "./Brand";
import { examples } from "./component-fixtures";
import type { PartName } from "./parts";

export const samples = {
	Surface: <Surface {...examples.Surface} />,
	Passage: <Passage {...examples.Passage} />,
	Reference: <ReferencePage {...examples.Reference} />,

	Workspace: <Workspace {...examples.Workspace} />,
	CompareVersions: <CompareVersions {...examples.CompareVersions} />,
	CommentedPage: <CommentedPage {...examples.CommentedPage} />,
	DocumentLibrary: <DocumentLibrary {...examples.DocumentLibrary} />,
	DocumentExcerpt: <DocumentExcerpt {...examples.DocumentExcerpt} />,
	Preview: <NativePreview {...examples.Preview} />,
	Evidence: <NativeEvidence {...examples.Evidence} />,
	DocumentPage: <DocumentPage {...examples.DocumentPage} />,
	MobileComments: <MobileComments {...examples.MobileComments} />,
	Brand: <Brand {...examples.Brand} />,
	Mark: <Mark {...examples.Mark} />,
	Kind: <Kind {...examples.Kind} />,
	DocumentStatus: <DocumentStatus {...examples.DocumentStatus} />,
	Badge: <Badge {...examples.Badge} />,
	Button: <Button {...examples.Button} />,
	Switch: <Switch {...examples.Switch} />,
	KeyboardShortcut: <KeyboardShortcut {...examples.KeyboardShortcut} />,
	Text: <Text {...examples.Text} />,
	EditorHeading: <EditorHeading {...examples.EditorHeading} />,
	Highlight: <Highlight {...examples.Highlight} />,
	TextColor: <TextColor {...examples.TextColor} />,
	Code: <Code {...examples.Code} />,
	Rule: <Rule {...examples.Rule} />,
	Placeholder: <Placeholder {...examples.Placeholder} />,
	DocumentLink: <DocumentLink {...examples.DocumentLink} />,
	Timestamp: <Timestamp {...examples.Timestamp} />,
	ReadingTime: <ReadingTime {...examples.ReadingTime} />,
	Counter: <Counter {...examples.Counter} />,
	TaskCount: <TaskCount {...examples.TaskCount} />,
	TeamLogo: <TeamLogo {...examples.TeamLogo} />,
	PageIcon: <PageIcon {...examples.PageIcon} />,
	CollectionIcon: <OutlineCollectionIcon {...examples.CollectionIcon} />,
	Avatar: <Avatar {...examples.Avatar} />,
	Presence: <Presence {...examples.Presence} />,
	AvatarStack: <AvatarStack {...examples.AvatarStack} />,
	Mention: <Mention {...examples.Mention} />,
	DocumentMention: <DocumentMention {...examples.DocumentMention} />,
	LiveSelection: <LiveSelection {...examples.LiveSelection} />,
	UnreadBadge: <UnreadBadge {...examples.UnreadBadge} />,
	SearchHighlight: <SearchHighlight {...examples.SearchHighlight} />,
	Progress: <Progress {...examples.Progress} />,
	PlaceholderText: <PlaceholderText {...examples.PlaceholderText} />,
	Row: <DocumentRow {...examples.Row} />,
	DocumentCard: <DocumentCard {...examples.DocumentCard} />,
	PinnedDocuments: <PinnedDocuments {...examples.PinnedDocuments} />,
	DocumentPreview: <DocumentPreview {...examples.DocumentPreview} />,
	DocumentNotice: <DocumentNotice {...examples.DocumentNotice} />,
	DocumentMeta: <DocumentMeta {...examples.DocumentMeta} />,
	Byline: <Byline {...examples.Byline} />,
	DocumentStats: <DocumentStats {...examples.DocumentStats} />,
	Insights: <Insights {...examples.Insights} />,
	WorkspaceSidebar: <WorkspaceSidebar {...examples.WorkspaceSidebar} />,
	CollectionHeading: <CollectionHeading {...examples.CollectionHeading} />,
	CollectionTree: <CollectionTree {...examples.CollectionTree} />,
	Breadcrumb: <DocumentPath {...examples.Breadcrumb} />,
	Contents: <Contents {...examples.Contents} />,
	Backlinks: <Backlinks {...examples.Backlinks} />,
	FindDocument: <FindDocument {...examples.FindDocument} />,
	ListState: <ListState {...examples.ListState} />,
	Thread: <CommentThread {...examples.Thread} />,
	Comment: <Comments {...examples.Comment} />,
	CommentDrawer: <CommentDrawer {...examples.CommentDrawer} />,
	CommentDraft: <CommentDraft {...examples.CommentDraft} />,
	ThreadMenu: <ThreadMenu {...examples.ThreadMenu} />,
	Reaction: <Reactions {...examples.Reaction} />,
	Notification: <Notification {...examples.Notification} />,
	Contributors: <Contributors {...examples.Contributors} />,
	Sharing: <Sharing {...examples.Sharing} />,
	PublicAccess: <PublicAccess {...examples.PublicAccess} />,
	ShareSettings: <ShareSettings {...examples.ShareSettings} />,
	RevisionHistory: <RevisionHistory {...examples.RevisionHistory} />,
	HistoryLine: <HistoryLine {...examples.HistoryLine} />,
	RevisionDiff: <RevisionDiff {...examples.RevisionDiff} />,
	RecordedEvent: <RecordedEvent {...examples.RecordedEvent} />,
	ChangePosition: <ChangePosition {...examples.ChangePosition} />,
	RevisionCommands: <RevisionCommands {...examples.RevisionCommands} />,
	DocumentCommands: <DocumentCommands {...examples.DocumentCommands} />,
	PageTools: <PageTools {...examples.PageTools} />,
	CommandMenu: <CommandMenu {...examples.CommandMenu} />,
	Formatting: <Formatting {...examples.Formatting} />,
	Template: <Template {...examples.Template} />,
	TemplatePicker: <TemplatePicker {...examples.TemplatePicker} />,
	Alert: <Notice {...examples.Alert} />,
	NoticeMenu: <NoticeMenu {...examples.NoticeMenu} />,
	TodoList: <TodoList {...examples.TodoList} />,
	ToggleBlock: <ToggleBlock {...examples.ToggleBlock} />,
	FileAttachment: <FileAttachment {...examples.FileAttachment} />,
	DataTable: <DataTable {...examples.DataTable} />,
	TableTools: <TableTools {...examples.TableTools} />,
	CodeBlock: <CodeBlock {...examples.CodeBlock} />,
	ColorPalette: <ColorPalette {...examples.ColorPalette} />,
	Toast: <Toast {...examples.Toast} />,
	Offline: <Offline {...examples.Offline} />,
} satisfies Record<PartName, ReactNode>;
