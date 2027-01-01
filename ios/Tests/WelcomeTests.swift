import XCTest
@testable import Galaxios

final class WelcomeTests: XCTestCase {
    func testShowsOnlyBeforeTheFirstSetup() {
        XCTAssertTrue(WelcomeView.isDue(seen: false, hasWatch: false))
        // Updating from a version without the note
        XCTAssertFalse(WelcomeView.isDue(seen: false, hasWatch: true))
        XCTAssertFalse(WelcomeView.isDue(seen: true, hasWatch: false))
        XCTAssertFalse(WelcomeView.isDue(seen: true, hasWatch: true))
    }
}
