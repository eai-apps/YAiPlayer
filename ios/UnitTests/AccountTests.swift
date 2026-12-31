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
}
