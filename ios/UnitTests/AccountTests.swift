// Copyright (C) 2026 YAi. All rights reserved.
import CryptoKit
import XCTest
@testable import YAiPlayer

/// Строки сделаны кодом сайта на вымышленных данных: iPhone обязан открыть то же, что сайт и Android.
final class AccountTests: XCTestCase {
    private let password = "проверка-Пароль-1"
    private let code = "ABCD-EFGH-JKMN-PQRS-TUVW-XYZ2"
    private let dataKey = "oG0mefGyP_sZ4M-czxB6VT3kDyjhpMm1pJNnjvf9Av8"
    private let keys: [String: String] = [
        "keySalt": "9wUQy1RyXLrL2V6oq2ed6g",
        "wrappedByPassword": "Iw5lo-jwKxKwj2dhEpMpQNbOALnuOB4UDhB1aJvLV2jJP82M6rWZEE0HeWqANGux0YDJAFTtRmyRRI4n",
        "wrappedByRecovery": "9XMml5jlpNH8Q_ldcmzor6wYNL9A2FjPatWbpXBNteBcsQpmfV5NXf6D_G4gZ03qltNEtiS296mAMXWtvlt5KmTr0eXCQJX-jC3eQQ",
        "publicKey": "BIXNFmsdzFggpbFCN7SiiburSZbHR73Dq-eJYcKDGdALiVQ61GSP-lPxAiEEjHSnWLvdef5vQMjXlGzXdi6uHxc",
        "wrappedPrivateKey": "zLcvIsDlyiXJ0DO975RYFBswiXyjd2fAmDXp3BQTkiwLgmr_AL66ZDMim5xJkxY-nWzcwVMhiFpqlVYimf2kEcli3UMq23FpJQPNXol036Hwhaa2QFRVjK0HLApoz0A52_euet-HeCtsXmXq4N8w4UpylhHOx6ccVilDU1ro7Cex5RbRhSVyN1_K0rsrzeDE5L2Ea1ZlBwZFfr9ul9psNj5Qirt_Pg",
    ]
    private let secret = "waSpWMmqVtTMvRLqYnCvtxhZIjX4kozeBFoQS2Ys2XrrphQAp7B4uilJD3ILc25hEua_j5cZ4uh2gsDGPABKt67k3RO2jrsMul--dho7TgnRBaxwglalxgpeKMl3"
    private let devicePrivate = "MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgEkuzyBFBSwvJBNNRBmj41VI0GkcFpRAyjxHUeiS_W0uhRANCAASfpkm1utW_zsTrGrw25R1Zyp9KRphOhzmEOhUcMoOrRmw9JHQ-A3JXSI2M228sL2Pp3UlywZzL1r-ZP0gcFDPG"
    private let wrapped = "BB_tPvMIv9iTA5fMxsqzncdTvH7oeZ1j8Xr0EkZyfRphk6yj663h1n_4M9Gm1EnQb45gjWP66v3ryNUwDu2hNWEH1l3y7QHci5qFWrX7HBP3tjv5QHNcipT8TFuBL1rRBVuZOPqDeZDTynhzEaQGbWJCHxRVEZZjSgvFUXI"
    private let inbox = "BP8ppZzP-XmH7RtDxUQ3Q3SNduQ58JfyAHFqU6yNz37WMFStTHd8Dv5cTv7mcD4nD76LK-ebeibgCcYLnqEPz840JD6q8iMctxiBK3ftLo5JArgHVdeQIuUyNtPL5lBupCLg2J-gSgR60tnhneWR_GeLzT_Z45bl"

    func testOpensWhatTheSiteSealed() throws {
        let key = try AccountCrypto.unb64(dataKey)
        XCTAssertEqual(try AccountCrypto.unlock(password: password, keys: keys), key)
        XCTAssertEqual(try AccountCrypto.unlock(recovery: code.lowercased(), keys: keys), key)
        XCTAssertThrowsError(try AccountCrypto.unlock(password: password + "x", keys: keys))
        let body = try AccountCrypto.decrypt(key, secret)
        XCTAssertEqual(body["url"] as? String, "http://example.invalid/list.m3u?t=1")
        XCTAssertEqual(body["имя"] as? String, "тест")
        let device = try P256.KeyAgreement.PrivateKey(derRepresentation: AccountCrypto.unb64(devicePrivate))
        XCTAssertEqual(try AccountCrypto.unwrapOnDevice(device, wrapped), key)
        let gift = try AccountCrypto.openInbox(key, wrappedPrivateKey: keys["wrappedPrivateKey"]!, sealed: inbox)
        XCTAssertEqual(gift["mac"] as? String, "00:1A:79:00:00:01")
    }

    func testOwnKeysRoundTrip() throws {
        let code = AccountCrypto.newRecoveryCode()
        XCTAssertEqual(code.count, 29)
        let made = try AccountCrypto.newAccountKeys(password: password, recovery: code)
        XCTAssertEqual(try AccountCrypto.unlock(password: password, keys: made.keys), made.dataKey)
        XCTAssertEqual(try AccountCrypto.unlock(recovery: code, keys: made.keys), made.dataKey)
        XCTAssertFalse(made.keys.values.contains { $0.contains("=") || $0.contains("+") || $0.contains("/") })
        let device = P256.KeyAgreement.PrivateKey()
        let sent = try AccountCrypto.wrapForDevice(made.dataKey, publicKey: AccountCrypto.b64(device.publicKey.x963Representation))
        XCTAssertEqual(try AccountCrypto.unwrapOnDevice(device, sent), made.dataKey)
    }

    private func item(_ rid: String, _ at: Int64) -> [String: Any] { ["t": "LIVE", "rid": rid, "name": rid, "at": at] }

    func testFavoritesNeverLoseWhatThisDeviceDoesNotHave() {
        // Чужая запись остаётся в аккаунте, хотя такого канала здесь нет.
        let first = AccountMerge.favorites(server: [item("a", 1)], local: [item("b", 2)], placed: [], now: 10)
        XCTAssertEqual(Set(first.items.compactMap { $0["rid"] as? String }), ["a", "b"])
        XCTAssertTrue(first.changed)
        // Раньше сошлись на «a», здесь его убрали: уходит и из аккаунта.
        let key = AccountMerge.key(item("a", 1))
        let second = AccountMerge.favorites(server: [item("a", 1)], local: [], placed: [key], now: 10)
        XCTAssertTrue(second.items.isEmpty)
        // Убрали на другом устройстве: уходит отсюда.
        let third = AccountMerge.favorites(server: [], local: [item("a", 1)], placed: [key], now: 10)
        XCTAssertEqual(third.drop, [key])
    }

    func testWatchedKeepsTheLaterTime() {
        let merged = AccountMerge.watched(server: [item("a", 5)], gone: [], local: [item("a", 9)], placed: [:], now: 20)
        XCTAssertEqual(merged.items.first.map(AccountMerge.at), 9)
        let removed = AccountMerge.watched(server: [], gone: [item("a", 12)], local: [item("a", 9)], placed: [:], now: 20)
        XCTAssertTrue(removed.items.isEmpty)
        XCTAssertEqual(removed.drop.count, 1)
    }

    func testEditOrder() {
        XCTAssertEqual(PlaylistEdit.sorted(["a", "b", "c", "d"], ["c", "a"]) { $0 }, ["c", "a", "b", "d"])
    }

    func testScoreboard() {
        let body = """
        {"events":[{"id":"1","date":"2026-12-30T19:30Z","competitions":[{"venue":{"fullName":"Arena"},"competitors":[
        {"homeAway":"away","score":"1","team":{"displayName":"Borussia Dortmund","logo":""}},
        {"homeAway":"home","score":"2","team":{"displayName":"Bayern Munich","logo":""}}],"status":{"type":{"state":"in","shortDetail":"55'"}}}]}]}
        """
        let match = Matches.parse(Data(body.utf8), league: "Bundesliga").first
        XCTAssertEqual(match?.home.name, "Bayern Munich")
        XCTAssertEqual(match?.home.score, "2")
        XCTAssertEqual(match?.start, 1_798_659_000)
        XCTAssertTrue(Matches.words("Bayern Munich").contains("Бавария"))
    }

    func testAdbKeyAndPackets() throws {
        let hex = Array("98f135d25f557203301850c5a38fd547923a736994e3bf911a61dbe22e44158bae97ba94d0eda82f8f6d05584ef8aa38922766581e27a1c08a6a63ec24ede6a46b4cb2424a23d5962217beaddbc496cb8e81973e0becd7b03898d190f9ebdacc0cb1e29c658cda1495e60af593bd04cf0fd630f1f29d0da9953f48f1a09f76b5a170b33839263059f28c105d1fb17c2390c192cfd3ac94af0f21ddb66cad4a268d116ece1738f7d93d9c172411e20b8f6b0d549b6f03675a1600a35a099950d836f675cc81e74ef5e8e25d940ed904759531985d5d9dc9f81818e811892f902bd23f0824128b2f330c5c7fd0a6a3a4506513270e269e0d37f2a74de452e6b439")
        let number = stride(from: 0, to: hex.count, by: 2).map { UInt8(String(hex[$0...$0 + 1]), radix: 16)! }
        let sum = SHA256.hash(data: AdbWire.publicKey(modulus: [0] + number, exponent: 65537)).map { String(format: "%02x", $0) }.joined()
        XCTAssertEqual(sum, "6d27a14cb13f9fa799d93e3824f815a3812cd28af79692d7f18656b26d204fd8")
        let packed = AdbWire.pack(.init(command: AdbWire.connect, first: 0x0100_0000, second: 4096, body: Data("host::\0".utf8)))
        XCTAssertEqual(packed.prefix(4), Data("CNXN".utf8))
        XCTAssertEqual(AdbWire.head(packed.prefix(24))?.size, 7)
        XCTAssertNil(AdbWire.head(Data(count: 24)))
    }

    func testTvAppsProtection() {
        XCTAssertTrue(TvApps.locked("com.google.android.gms", home: [], keyboard: ""))
        XCTAssertTrue(TvApps.locked("com.vendor.start", home: ["com.vendor.start"], keyboard: ""))
        XCTAssertTrue(TvApps.locked("com.vendor.keys", home: [], keyboard: "com.vendor.keys"))
        XCTAssertTrue(TvApps.locked("com.yai.iptv.player.tv", home: [], keyboard: ""))
        XCTAssertFalse(TvApps.locked("com.vendor.games", home: [], keyboard: ""))
        XCTAssertEqual(TvApps.names("package:com.a.b\npackage:x; rm -rf\nerror\n"), ["com.a.b"])
    }

    func testSettingsMerge() {
        // Впервые на устройстве: верх берёт аккаунт, ключи Android остаются.
        let first = SettingsMerge.merge(local: ["language": "ru"], last: nil, lastAt: [:], server: ["ios_language": "de", "theme_mode": "DARK"], serverAt: ["ios_language": 5], now: 10)
        XCTAssertEqual(first.apply, ["language": "de"])
        XCTAssertFalse(first.push)
        XCTAssertEqual(first.values["theme_mode"] as? String, "DARK")
        let second = SettingsMerge.merge(local: ["language": "uk"], last: ["language": "de"], lastAt: ["language": 5], server: ["ios_language": "de"], serverAt: ["ios_language": 5], now: 10)
        XCTAssertTrue(second.push)
        XCTAssertEqual(second.values["ios_language"] as? String, "uk")
    }

    func testQrAndTable() {
        let server = QrScan.xtream("http://example.invalid:8080/get.php?username=a&password=b&type=m3u_plus")
        XCTAssertEqual(server?.server, "http://example.invalid:8080")
        XCTAssertEqual(server?.password, "b")
        XCTAssertNil(QrScan.xtream("http://example.invalid/list.m3u"))
        let body = """
        {"children":[{"name":"League","standings":{"entries":[{"team":{"displayName":"Arsenal","logos":[]},"stats":[{"name":"gamesPlayed","displayValue":"18"},{"name":"points","displayValue":"41"}]}]}}]}
        """
        XCTAssertEqual(Matches.parseTable(Data(body.utf8), soccer: true).rows.first?.values, ["18", "–", "41"])
    }
}
