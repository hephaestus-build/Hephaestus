import Foundation
import OpenAPIURLSession

extension Client {
  init(apiURL: URL) {
    self.init(serverURL: apiURL, transport: URLSessionTransport())
  }
}
