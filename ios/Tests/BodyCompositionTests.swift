import XCTest
@testable import Galaxios

final class BodyCompositionTests: XCTestCase {

    func testParsesFullWatchBiaPayloadAndClassifiesBodyTypes() {
        let reading = WatchReading([
            "id": "body-1765330000",
            "kind": "body",
            "at": 1_765_330_000.0,
            "fat": 16.5,
            "fatMass": 11.6,
            "muscle": 30.1,
            "musclePct": 43.0,
            "water": 42.0,
            "lean": 58.4,
            "leanPct": 83.4,
            "bmr": 1680.0,
            "impedance": 510.2,
            "phaseAngle": 6.4,
            "weight": 70.0,
            "height": 175.0,
            "bmi": 22.9,
            "age": 25.0,
            "male": 1.0
        ])!

        let analysis = BodyAnalysis(reading: reading)
        XCTAssertNotNil(analysis)
        XCTAssertEqual(analysis?.bmi ?? 0, 22.9, accuracy: 0.05)
        XCTAssertEqual(analysis?.bmiZone, .normal)
        XCTAssertEqual(analysis?.fatZone, .normal)
        XCTAssertEqual(analysis?.muscleZone, .normal)
        XCTAssertEqual(analysis?.waterZone, .normal)
        XCTAssertEqual(analysis?.bodyType, .iShape)
        XCTAssertEqual(analysis?.bmrKcal, 1680)
        XCTAssertEqual(analysis?.impedanceOhm ?? 0, 510.2, accuracy: 0.05)

        let extracted = BodyProfile(reading: reading)
        XCTAssertEqual(extracted, BodyProfile(heightCm: 175, weightKg: 70, isMale: true, age: 25))
    }

    func testBackwardsCompatibleWithLegacyBodyReadingUsingFallbackProfile() {
        let legacy = WatchReading([
            "id": "body-legacy",
            "kind": "body",
            "at": 1_765_330_000.0,
            "fat": 27.0,
            "muscle": 24.0,
            "water": 38.0,
            "lean": 54.0,
            "bmr": 1590.0,
            "weight": 74.0
        ])!
        let fallback = BodyProfile(heightCm: 172, weightKg: 74, isMale: true, age: 28)
        let analysis = BodyAnalysis(reading: legacy, fallbackProfile: fallback)
        XCTAssertNotNil(analysis)
        XCTAssertEqual(analysis?.bodyType, .cShape)
        XCTAssertEqual(analysis?.fatZone, .high)
        XCTAssertEqual(analysis?.bmi ?? 0, 25.0, accuracy: 0.1)
    }

    func testBodyReportPDFWritesNonEmptyFile() throws {
        let reading = WatchReading([
            "id": "body-pdf",
            "kind": "body",
            "at": 1_765_330_000.0,
            "fat": 14.0,
            "muscle": 34.5,
            "musclePct": 47.9,
            "water": 44.0,
            "lean": 61.9,
            "bmr": 1750.0,
            "weight": 72.0,
            "height": 178.0,
            "male": 1.0,
            "age": 26.0
        ])!
        let analysis = try XCTUnwrap(BodyAnalysis(reading: reading))
        XCTAssertEqual(analysis.bodyType, .dShape)
        let url = try XCTUnwrap(BodyReportPDF.write(analysis, watchName: "Galaxy Watch6 Classic"))
        defer { try? FileManager.default.removeItem(at: url) }
        let attrs = try FileManager.default.attributesOfItem(atPath: url.path)
        XCTAssertGreaterThan((attrs[.size] as? Int) ?? 0, 1000)
    }

    func testBodyProfilePicksUpHealthUpdatesUnlessManuallyEdited() throws {
        let cachedFromHealth = BodyProfile(heightCm: 175, weightKg: 72.0, isMale: true, age: 25, manuallyEdited: false)
        let updatedHealth = BodyProfile(heightCm: 175, weightKg: 70.5, isMale: true, age: 25, manuallyEdited: false)

        // Non-manual profile continues accepting fresher Apple Health weight changes
        let resolvedAuto = BodyProfile.resolve(local: cachedFromHealth, health: updatedHealth)
        XCTAssertEqual(resolvedAuto?.weightKg, 70.5)

        // Hand-edited profile stays intact even if Apple Health returns different numbers
        let manual = BodyProfile(heightCm: 175, weightKg: 69.0, isMale: true, age: 25, manuallyEdited: true)
        let resolvedManual = BodyProfile.resolve(local: manual, health: updatedHealth)
        XCTAssertEqual(resolvedManual?.weightKg, 69.0)

        // When Apple Health is unavailable (e.g. SideStore), falls back to saved local profile
        XCTAssertEqual(BodyProfile.resolve(local: cachedFromHealth, health: nil)?.weightKg, 72.0)

        // Legacy persisted JSON without manuallyEdited decodes safely as false
        let legacyJson = Data(#"{"heightCm":170,"weightKg":65.5,"isMale":true,"age":24}"#.utf8)
        let decoded = try JSONDecoder().decode(BodyProfile.self, from: legacyJson)
        XCTAssertFalse(decoded.manuallyEdited)
        XCTAssertEqual(decoded.weightKg, 65.5)
    }
}
