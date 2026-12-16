import Foundation
import Testing

@testable import Hephaestus

final class WorkspaceTests {
  @Test func workspaceRetainsAnUnknownStatus() throws {
    let bundle = Bundle(for: WorkspaceTests.self)
    let url = try #require(
      bundle.url(forResource: "workspace-list-item-unknown-status", withExtension: "json")
    )
    let decoder = JSONDecoder()
    decoder.dateDecodingStrategy = .iso8601
    let data = try Data(contentsOf: url)
    let item = try decoder.decode(Components.Schemas.WorkspaceListItem.self, from: data)
    #expect(item.workspaceSlug == "octo-org")
    #expect(item.status == "PAUSED_IN_A_LATER_RELEASE")
  }
}
