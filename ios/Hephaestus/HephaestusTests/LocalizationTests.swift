import Foundation
import Testing

@Test func appBundlesTheWelcomeMessage() {
  let greeting = Bundle.main.localizedString(forKey: "Hello, world!", value: "Missing", table: nil)
  #expect(greeting == "Hello, world!")
}
