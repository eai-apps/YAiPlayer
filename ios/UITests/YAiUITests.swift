// Copyright (C) 2026 YAi. All rights reserved.
import Network
import XCTest
import UIKit

final class YAiUITests: XCTestCase {
    override func setUp() {
        super.setUp()
        continueAfterFailure = false
        if XCUIDevice.shared.orientation != .portrait { XCUIDevice.shared.orientation = .portrait }
    }

    /// После «Гость» идут плитки: пока источников меньше двух.
    private func passGuestStart(_ app: XCUIApplication) {
        let next = app.buttons["guest-continue"]
        if next.waitForExistence(timeout: 3) { next.tap() }
    }

    private func enterGuest(_ app: XCUIApplication) {
        let guest = app.buttons["profile-guest"]
        XCTAssertTrue(guest.waitForExistence(timeout: 15))
        let ready = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in guest.isHittable }, object: guest)
        XCTAssertEqual(XCTWaiter.wait(for: [ready], timeout: 10), .completed)
        for _ in 0..<2 {
            if !guest.exists { passGuestStart(app); return }
            guest.tap()
            let left = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: guest)
            if XCTWaiter.wait(for: [left], timeout: 8) == .completed { passGuestStart(app); return }
        }
        XCTFail("Guest profile remained on screen")
    }

    private func openLibrary(_ app: XCUIApplication, series: Bool) {
        app.buttons["tab-library"].tap()
        let kind = app.segmentedControls["library-kind"].buttons.element(boundBy: series ? 1 : 0)
        XCTAssertTrue(kind.waitForExistence(timeout: 8))
        kind.tap()
    }

    /// Спорт открывается, лиги выбираются, список каналов на месте. Сами матчи зависят от дня.
    func testSportAndOwnOrder() {
        let app = startDemo()
        app.buttons["tab-sport"].tap()
        XCTAssertTrue(app.buttons["sport-day-0"].waitForExistence(timeout: 10))
        Thread.sleep(forTimeInterval: 5)
        attach(app, name: "sport")
        if app.buttons["match"].firstMatch.exists {
            app.buttons["match"].firstMatch.tap()
            attach(app, name: "sport-match")
            app.navigationBars.buttons["Готово"].firstMatch.tap()
        }
        if app.buttons["league-table"].firstMatch.exists {
            app.buttons["league-table"].firstMatch.tap()
            Thread.sleep(forTimeInterval: 4)
            attach(app, name: "sport-table")
            app.navigationBars.buttons.firstMatch.tap()
        }
        app.segmentedControls["sport-mode"].buttons.element(boundBy: 1).tap()
        attach(app, name: "sport-channels")
        app.buttons["tab-home"].tap()
        app.buttons["home-settings"].tap()
        clear(app.buttons["settings-own_list"], in: app)
        app.buttons["settings-own_list"].tap()
        XCTAssertTrue(app.buttons["Показывать"].firstMatch.waitForExistence(timeout: 10), "Список категорий")
        attach(app, name: "own-list")
    }

    func testGuestOpensHomeAndSettings() {
        let app = XCUIApplication()
        app.launchArguments = ["-showSport", "YES", "-look.guest", "classic", "-yai-reset"]
        app.launch()
        let guest = app.buttons["profile-guest"]
        XCTAssertTrue(guest.waitForExistence(timeout: 8))
        attach(app, name: "welcome")
        enterGuest(app)
        attach(app, name: "home")
        XCTAssertTrue(app.buttons["tab-home"].waitForExistence(timeout: 5))
        app.buttons["tab-live"].tap()
        app.buttons["tab-guide"].tap()
        openLibrary(app, series: false)
        app.buttons["tab-home"].tap()
        app.buttons["home-settings"].tap()
        XCTAssertTrue(app.buttons["settings-sources"].waitForExistence(timeout: 5))
        attach(app, name: "settings")
    }

    func testAddPlaylistPathShowsEditor() {
        let app = XCUIApplication()
        app.launchArguments = ["-showSport", "YES", "-look.guest", "classic", "-yai-reset"]
        app.launch()
        enterGuest(app)
        XCTAssertTrue(app.buttons["home-settings"].waitForExistence(timeout: 12))
        app.buttons["home-settings"].tap()
        app.buttons["settings-sources"].tap()
        let add = app.buttons["add-source"]
        XCTAssertTrue(add.waitForExistence(timeout: 5))
        add.tap()
        XCTAssertTrue(app.buttons["choose-m3u"].waitForExistence(timeout: 10))
        attach(app, name: "source-types")
        app.buttons["choose-m3u"].tap()
        XCTAssertTrue(app.textFields["source-url"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["source-file"].isEnabled)
        XCTAssertTrue(app.textFields["source-epg"].exists)
        attach(app, name: "source-editor")
        XCTAssertTrue(app.segmentedControls["source-kind"].exists)
        app.buttons["Stalker"].tap()
        XCTAssertTrue(app.textFields["source-mac"].waitForExistence(timeout: 8))
        attach(app, name: "source-stalker")
        XCTAssertTrue(app.buttons["generate-mac"].isEnabled)
        app.buttons["generate-mac"].tap()
        XCTAssertTrue(app.buttons["copy-mac"].isEnabled)
        app.buttons["Xtream"].tap()
        XCTAssertTrue(app.textFields["source-login"].waitForExistence(timeout: 8))
        attach(app, name: "source-xtream")
    }

    func testAddCheckSaveChannelsPlayback() throws {
        let server = try FixtureServer()
        defer { server.stop() }
        let app = XCUIApplication()
        app.launchArguments = ["-showSport", "YES", "-look.guest", "classic", "-yai-reset"]
        app.launch()
        XCTAssertTrue(app.buttons["profile-guest"].waitForExistence(timeout: 8))
        enterGuest(app)
        app.buttons["home-settings"].tap()
        app.buttons["settings-sources"].tap()
        app.buttons["add-source"].tap()
        app.buttons["choose-m3u"].tap()
        let url = app.textFields["source-url"]
        XCTAssertTrue(url.waitForExistence(timeout: 5))
        url.tap()
        url.typeText(server.playlistURL)
        let name = app.textFields["source-name"]
        XCTAssertLessThan(url.frame.minY, name.frame.minY, "Ссылка стоит первой")
        name.tap()
        name.typeText("Проверка\n")
        XCTAssertTrue(app.buttons["source-check"].isHittable)
        app.buttons["source-check"].tap()
        XCTAssertTrue(app.staticTexts["source-verified"].waitForExistence(timeout: 35))
        XCTAssertTrue(app.buttons["source-save"].isHittable)
        XCTAssertTrue(app.descendants(matching: .any)["source-groups"].exists)
        app.buttons["source-save"].tap()
        XCTAssertTrue(app.buttons["add-source"].waitForExistence(timeout: 12))
        app.navigationBars.buttons.firstMatch.tap()
        XCTAssertTrue(app.buttons["settings-close"].waitForExistence(timeout: 8))
        app.buttons["settings-close"].tap()
        XCTAssertTrue(app.buttons["tab-live"].waitForExistence(timeout: 5))
        app.buttons["tab-live"].tap()
        let channel = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'live-' AND identifier CONTAINS '|'")).firstMatch
        XCTAssertTrue(channel.waitForExistence(timeout: 8))
        channel.tap()
        XCTAssertTrue(app.buttons["player-play"].waitForExistence(timeout: 8))
        XCTAssertTrue(app.buttons["player-close"].exists)
        XCTAssertTrue(app.staticTexts["video-ready-AVPlayer"].waitForExistence(timeout: 35))
        attach(app, name: "playlist-path")
        app.buttons["player-close"].tap()
        app.buttons["tab-guide"].tap()
        let field = app.textFields["guide-search"]
        field.tap()
        field.typeText("Event 45")
        let last = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'guide-' AND label CONTAINS 'Event 45'")).firstMatch
        XCTAssertTrue(last.waitForExistence(timeout: 10), "Third XMLTV file, channel 45")
        attach(app, name: "guide-third-source")
    }

    func testDemoPlaylistOpensChannel() {
        let app = XCUIApplication()
        app.launchArguments = ["-showSport", "YES", "-look.guest", "classic", "-yai-reset"]
        app.launch()
        enterGuest(app)
        let demo = app.buttons["load-demo"]
        XCTAssertTrue(demo.waitForExistence(timeout: 5))
        demo.tap()
        app.buttons["tab-live"].tap()
        let channel = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'live-' AND identifier CONTAINS '|'")).firstMatch
        XCTAssertTrue(channel.waitForExistence(timeout: 15))
        attach(app, name: "live")
        app.buttons["live-schedule"].tap()
        _ = app.staticTexts["schedule-day"].waitForExistence(timeout: 10)
        attach(app, name: "schedule")
        app.buttons["schedule-close"].tap()
        XCTAssertTrue(app.buttons["live-category"].waitForExistence(timeout: 8))
        channel.tap()
        XCTAssertTrue(app.buttons["player-close"].waitForExistence(timeout: 8))
        _ = app.staticTexts["video-ready-AVPlayer"].waitForExistence(timeout: 18)
        attach(app, name: "player")
        for id in ["player-play", "player-audio", "player-subs", "player-aspect", "player-sleep", "player-fav"] {
            XCTAssertTrue(app.buttons[id].waitForExistence(timeout: 3), id)
            app.buttons[id].tap()
            if id == "player-sleep" {
                let thirty = app.buttons["30 мин"].firstMatch
                XCTAssertTrue(thirty.waitForExistence(timeout: 5))
                attach(app, name: "sleep-timer")
                thirty.tap()
                XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "identifier == 'player-line' AND label CONTAINS '☾'")).firstMatch.waitForExistence(timeout: 5))
            }
        }
        app.buttons["player-lock"].tap()
        XCTAssertTrue(app.buttons["player-unlock"].waitForExistence(timeout: 3))
        app.buttons["player-unlock"].tap()
        app.buttons["player-close"].tap()
    }

    func testGuideAndSearchAfterDemo() {
        let app = XCUIApplication()
        app.launchArguments = ["-showSport", "YES", "-look.guest", "classic", "-yai-reset"]
        app.launch()
        enterGuest(app)
        let demo = app.buttons["load-demo"]
        XCTAssertTrue(demo.waitForExistence(timeout: 5))
        demo.tap()
        app.buttons["tab-guide"].tap()
        XCTAssertTrue(app.buttons["guide-prev"].waitForExistence(timeout: 5))
        attach(app, name: "guide")
        app.buttons["guide-prev"].tap()
        app.buttons["guide-next"].tap()
        app.buttons["guide-archive"].tap()
        app.buttons["guide-now"].tap()
        app.buttons["search-guide"].tap()
        XCTAssertTrue(app.textFields["global-search"].waitForExistence(timeout: 5))
        app.navigationBars.buttons.firstMatch.tap()
        openLibrary(app, series: true)
        attach(app, name: "shows")
        openLibrary(app, series: false)
        attach(app, name: "movies")
    }

    /// Демо открывается и ждёт свой экран; если экрана нет, остаётся снимок и дерево элементов.
    private func openDemo(_ app: XCUIApplication, _ target: XCUIElement) {
        let demo = app.buttons["load-demo"]
        XCTAssertTrue(demo.waitForExistence(timeout: 15))
        demo.tap()
        if target.waitForExistence(timeout: 60) { return }
        attach(app, name: "demo-missing")
        print("error: tree " + app.debugDescription.components(separatedBy: "\n").filter { $0.contains("identifier:") }.prefix(60).joined(separator: " ¦ "))
        XCTFail("Демо не открылось")
    }

    private func turn(_ side: UIDeviceOrientation) {
        // Симулятор планшета поворачивается не с первого раза.
        XCUIDevice.shared.orientation = side
        Thread.sleep(forTimeInterval: 3)
    }

    private func startDemo() -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = ["-showSport", "YES", "-look.guest", "classic", "-yai-reset"]
        app.launch()
        enterGuest(app)
        openDemo(app, app.buttons["home-banner"].firstMatch)
        attach(app, name: "home-content")
        return app
    }

    func testSourceLifecycle() {
        let app = startDemo()
        app.buttons["home-settings"].tap()
        app.buttons["settings-sources"].tap()
        attach(app, name: "sources")
        XCTAssertFalse(app.buttons["edit-source"].isEnabled, "У демо нечего менять")
        app.buttons["toggle-source"].tap()
        attach(app, name: "source-disabled")
        app.buttons["toggle-source"].tap()
        app.buttons["refresh-source"].tap()
        XCTAssertTrue(app.buttons["delete-source"].waitForExistence(timeout: 8))
        app.buttons["delete-source"].tap()
        let confirm = app.buttons["Удалить"].firstMatch
        XCTAssertTrue(confirm.waitForExistence(timeout: 5))
        app.sheets.buttons["Удалить"].exists ? app.sheets.buttons["Удалить"].tap() : confirm.tap()
        let gone = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: app.buttons["edit-source"])
        XCTAssertEqual(XCTWaiter.wait(for: [gone], timeout: 8), .completed)
    }

    func testSeriesNavigation() {
        let app = startDemo()
        openLibrary(app, series: true)
        let show = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'movie-'")).firstMatch
        XCTAssertTrue(show.waitForExistence(timeout: 8))
        show.tap()
        let episodes = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'episode-'"))
        XCTAssertTrue(episodes.firstMatch.waitForExistence(timeout: 8))
        XCTAssertGreaterThanOrEqual(episodes.count, 2)
        XCTAssertTrue(app.buttons["season-1"].exists)
        attach(app, name: "series")
        episodes.firstMatch.tap()
        XCTAssertTrue(app.buttons["player-close"].waitForExistence(timeout: 8))
        app.buttons["player-close"].tap()
        show.tap()
        XCTAssertTrue(app.buttons["resume-episode"].waitForExistence(timeout: 8))
        app.buttons["next-episode"].tap()
        XCTAssertTrue(app.buttons["player-close"].waitForExistence(timeout: 8))
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'S1E2'")).firstMatch.exists)
        app.buttons["player-close"].tap()
        openLibrary(app, series: false)
        show.tap()
        app.buttons["mark-watched"].tap()
        app.buttons["play-movie"].tap()
        XCTAssertTrue(app.buttons["player-close"].waitForExistence(timeout: 8))
    }

    func testProfileAndSearch() {
        let app = XCUIApplication()
        app.launchArguments = ["-showSport", "YES", "-look.guest", "classic", "-yai-reset"]
        app.launch()
        app.buttons["new-profile"].tap()
        let name = app.textFields["new-profile-name"]
        XCTAssertTrue(name.waitForExistence(timeout: 8))
        name.tap()
        name.typeText("Test\n")
        reveal(app.secureTextFields["new-profile-pin"], in: app).tap()
        let pin = app.secureTextFields["new-profile-pin"]
        let temporary = String(Int.random(in: 1000...9999))
        pin.typeText(temporary)
        attach(app, name: "profile-new")
        reveal(app.buttons["add-profile"], in: app).tap()
        let made = app.buttons.matching(NSPredicate(format: "label == 'Test'")).firstMatch
        if !made.waitForExistence(timeout: 15) { attach(app, name: "profile-missing"); XCTFail("Профиль не появился"); return }
        made.tap()
        let field = app.alerts.secureTextFields.firstMatch
        XCTAssertTrue(field.waitForExistence(timeout: 6))
        field.tap()
        field.typeText(temporary)
        app.alerts.buttons["Проверить"].tap()
        XCTAssertTrue(app.buttons["load-demo"].waitForExistence(timeout: 8))
        app.buttons["load-demo"].tap()
        XCTAssertTrue(app.buttons["home-banner"].waitForExistence(timeout: 15))
        app.buttons["search-home"].tap()
        let search = app.textFields["global-search"]
        search.tap()
        search.typeText("YAiPlayer")
        attach(app, name: "search")
    }

    func testRemoteAndThemes() {
        let app = XCUIApplication()
        app.launchArguments = ["-showSport", "YES", "-yai-reset"]
        app.launch()
        app.buttons["look-vizo"].tap()
        attach(app, name: "welcome-vizo")
        app.buttons["open-remote"].tap()
        XCTAssertTrue(app.textFields["remote-host"].waitForExistence(timeout: 8))
        XCTAssertFalse(app.buttons["remote-connect"].isEnabled)
        XCTAssertTrue(app.buttons["remote-discover"].exists)
        attach(app, name: "remote")
    }

    func testSettingsPages() {
        // Все страницы подряд не укладываются в обычные семь минут.
        executionTimeAllowance = 900
        let app = startDemo()
        app.buttons["home-settings"].tap()
        for key in ["quick", "start", "theme", "layout", "titles", "player", "audio", "guide", "language", "parental", "local", "export", "log", "about"] {
            let item = app.buttons["settings-" + key]
            clear(item, in: app)
            item.tap()
            attach(app, name: "settings-" + key)
            if key == "theme" {
                for name in ["mint","blue","violet","green","amber"] {
                    let control = app.buttons["theme-" + name]
                    reveal(control, in: app).tap()
                    XCTAssertTrue(control.isSelected)
                }
            }
            if key == "language" {
                XCTAssertTrue(app.descendants(matching: .any)["settings-language"].exists)
            }
            if key == "guide" {
                XCTAssertTrue(app.descendants(matching: .any)["guide-mode"].exists)
                toggleTwice(reveal(app.switches["settings-wifi"], in: app))
                _ = reveal(app.descendants(matching: .any)["settings-days"], in: app)
                attach(app, name: "settings-guide-past")
                reveal(app.buttons["guide-coverage"], in: app).tap()
                attach(app, name: "coverage")
                app.navigationBars.buttons.firstMatch.tap()
            }
            if key == "player" {
                toggleTwice(app.switches["settings-preview"])
                XCTAssertTrue(app.descendants(matching: .any)["settings-engine"].exists)
                _ = reveal(app.descendants(matching: .any)["reconnect-count"], in: app)
            }
            if key == "export" {
                app.buttons["settings-export"].tap()
                XCTAssertTrue(app.descendants(matching: .any)["settings-share"].waitForExistence(timeout: 10))
                XCTAssertTrue(app.buttons["settings-import"].isEnabled)
            }
            if key == "local" { XCTAssertTrue(app.buttons["local-import"].isEnabled) }
            app.navigationBars.buttons.firstMatch.tap()
        }
        // Нижние вкладки в настройках есть только на телефоне.
        guard app.buttons["settings-tab-guide"].exists else { return }
        app.buttons["settings-tab-guide"].tap()
        XCTAssertTrue(app.buttons["guide-prev"].waitForExistence(timeout: 10))
    }

    /// Листает экран, пока нужное не станет доступно касанию.
    @discardableResult private func reveal(_ element: XCUIElement, in app: XCUIApplication) -> XCUIElement {
        for _ in 0..<7 where !(element.exists && element.isHittable) { app.swipeUp(velocity: .slow) }
        XCTAssertTrue(element.exists, element.identifier)
        return element
    }

    /// Поднимает плитку над нижними вкладками: иначе касание достаётся вкладке.
    private func clear(_ item: XCUIElement, in app: XCUIApplication) {
        let floor = app.frame.height - 130
        for _ in 0..<8 where !(item.exists && item.isHittable && item.frame.maxY < floor) { app.swipeUp(velocity: .slow) }
        XCTAssertTrue(item.exists, item.identifier)
    }

    private func toggleTwice(_ control: XCUIElement) {
        XCTAssertTrue(control.waitForExistence(timeout: 8))
        guard let before = control.value as? String, ["0","1"].contains(before) else {
            XCTFail("Missing initial switch state")
            return
        }
        for target in [before == "0" ? "1" : "0", before] {
            if control.frame.width < 90 {
                control.tap()
            } else {
                control.coordinate(withNormalizedOffset: CGVector(dx: 1, dy: 0.5))
                    .withOffset(CGVector(dx: -25, dy: 0)).tap()
            }
            let changed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "value == %@", target), object: control)
            XCTAssertEqual(XCTWaiter.wait(for: [changed], timeout: 12), .completed, control.identifier)
        }
    }

    /// Гость по умолчанию видит VIZO: категории, каналы, избранное, меню и настройки.
    func testVizoAndLite() {
        let app = XCUIApplication()
        app.launchArguments = ["-showSport", "YES", "-yai-reset"]
        app.launch()
        enterGuest(app)
        XCTAssertTrue(app.buttons["vizo-add"].waitForExistence(timeout: 8))
        attach(app, name: "vizo-empty")
        app.buttons["load-demo"].tap()
        XCTAssertTrue(app.buttons["vizo-all"].waitForExistence(timeout: 20))
        XCTAssertTrue(app.staticTexts["vizo-updated"].waitForExistence(timeout: 10))
        attach(app, name: "vizo-home")
        app.buttons["vizo-theme"].tap()
        XCTAssertTrue(app.staticTexts["look-best"].waitForExistence(timeout: 8))
        attach(app, name: "vizo-themes")
        app.buttons["look-close"].tap()
        app.buttons["vizo-all"].tap()
        XCTAssertTrue(app.buttons["vizo-view"].waitForExistence(timeout: 8))
        let channels = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'live-' AND identifier CONTAINS '|'"))
        XCTAssertTrue(channels.firstMatch.waitForExistence(timeout: 8))
        XCTAssertEqual(channels.count, 3)
        for name in ["tile", "list", "grid", "poster"] {
            attach(app, name: "vizo-channels-" + name)
            app.buttons["vizo-view"].tap()
        }
        app.buttons["vizo-back"].tap()
        app.buttons["vizo-menu"].tap()
        XCTAssertTrue(app.buttons["menu-vizo_sport"].waitForExistence(timeout: 8))
        attach(app, name: "vizo-menu")
        app.navigationBars.buttons.firstMatch.tap()
        app.buttons["vizo-guide"].tap()
        XCTAssertTrue(app.buttons["guide-prev"].waitForExistence(timeout: 8))
        attach(app, name: "vizo-guide")
        app.navigationBars.buttons.firstMatch.tap()
        app.buttons["vizo-settings"].tap()
        XCTAssertTrue(app.buttons["vizo-all-settings"].waitForExistence(timeout: 8))
        attach(app, name: "vizo-settings")
        app.buttons["vizo-profile"].tap()
        XCTAssertTrue(app.buttons["hub-add"].waitForExistence(timeout: 8))
        attach(app, name: "vizo-profile")
        app.navigationBars.buttons.firstMatch.tap()
        app.buttons["vizo-all-settings"].tap()
        app.buttons["settings-quick"].tap()
        app.segmentedControls["quick-mode"].buttons.element(boundBy: 1).tap()
        app.navigationBars.buttons.firstMatch.tap()
        XCTAssertTrue(app.segmentedControls["lite-mode"].waitForExistence(timeout: 8))
        attach(app, name: "lite-settings")
        app.buttons["settings-close"].tap()
        XCTAssertTrue(app.buttons["tab-favorites"].waitForExistence(timeout: 8))
        XCTAssertFalse(app.buttons["tab-library"].exists)
        attach(app, name: "lite-live")
        app.buttons["tab-favorites"].tap()
        attach(app, name: "lite-favorites")
        app.buttons["tab-guide"].tap()
        XCTAssertTrue(app.buttons["guide-prev"].waitForExistence(timeout: 6))
        attach(app, name: "lite-guide")
        app.buttons["lite-settings"].tap()
        XCTAssertTrue(app.textFields["settings-search"].waitForExistence(timeout: 8))
    }

    /// Избранное стоит по категориям, а «вперёд» в плеере переходит в следующую категорию.
    func testChannelFavoritesOrderAndZapping() {
        let app = XCUIApplication()
        app.launchArguments = ["-showSport", "YES", "-yai-reset"]
        app.launch()
        enterGuest(app)
        app.buttons["load-demo"].tap()
        XCTAssertTrue(app.buttons["vizo-all"].waitForExistence(timeout: 20))
        app.buttons["vizo-all"].tap()
        func channel(_ name: String) -> XCUIElement {
            app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'live-' AND label CONTAINS %@", name)).firstMatch
        }
        // Отмечаем в обратном порядке: на экране должен быть порядок провайдера.
        for name in ["Демо спорт", "Демо эфир"] {
            XCTAssertTrue(channel(name).waitForExistence(timeout: 10))
            channel(name).press(forDuration: 1.3)
            let heart = app.buttons["Избранное"].firstMatch
            XCTAssertTrue(heart.waitForExistence(timeout: 6))
            heart.tap()
            Thread.sleep(forTimeInterval: 0.8)
        }
        app.buttons["vizo-back"].tap()
        app.buttons["vizo-favorites"].tap()
        XCTAssertTrue(channel("Демо спорт").waitForExistence(timeout: 10))
        attach(app, name: "vizo-favorites")
        let headings = app.descendants(matching: .any).matching(identifier: "favorite-heading").allElementsBoundByIndex.map(\.label)
        XCTAssertEqual(headings.filter { !$0.isEmpty }, ["Эфир", "Спорт"])
        channel("Демо эфир").tap()
        let title = app.staticTexts["player-title"]
        XCTAssertTrue(title.waitForExistence(timeout: 12))
        XCTAssertEqual(title.label, "Демо эфир")
        app.buttons["player-next"].tap()
        let next = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == true AND label == 'Демо спорт'"), object: title)
        XCTAssertEqual(XCTWaiter.wait(for: [next], timeout: 25), .completed)
        attach(app, name: "vizo-player")
        app.buttons["player-close"].tap()
        XCTAssertTrue(channel("Демо спорт").waitForExistence(timeout: 10))
    }

    func testGuestStartTiles() {
        let app = XCUIApplication()
        app.launchArguments = ["-showSport", "YES", "-yai-reset"]
        app.launch()
        let guest = app.buttons["profile-guest"]
        XCTAssertTrue(guest.waitForExistence(timeout: 15))
        Thread.sleep(forTimeInterval: 1)
        guest.tap()
        for id in ["guest-first", "guest-second", "guest-account", "guest-continue"] {
            XCTAssertTrue(app.buttons[id].waitForExistence(timeout: 8), id)
        }
        attach(app, name: "guest-tiles")
    }

    /// Второй плейлист гостя уходит новому гостю, на третьем предлагается аккаунт.
    func testGuestsKeepOwnPlaylist() throws {
        let server = try FixtureServer()
        defer { server.stop() }
        let app = XCUIApplication()
        app.launchArguments = ["-showSport", "YES", "-yai-reset", "-autoSleep", "60"]
        app.launch()
        enterGuest(app)
        for step in 0..<2 {
            if step == 0 {
                XCTAssertTrue(app.buttons["vizo-add"].waitForExistence(timeout: 10))
                app.buttons["vizo-add"].tap()
            } else {
                app.buttons["vizo-settings"].tap()
                app.buttons["vizo-playlists"].tap()
                XCTAssertTrue(app.buttons["add-source"].waitForExistence(timeout: 8))
                app.buttons["add-source"].tap()
            }
            XCTAssertTrue(app.buttons["choose-m3u"].waitForExistence(timeout: 8))
            app.buttons["choose-m3u"].tap()
            let url = app.textFields["source-url"]
            XCTAssertTrue(url.waitForExistence(timeout: 8))
            url.tap()
            url.typeText(server.playlistURL + (step == 0 ? "" : "?second=1") + "\n")
            app.buttons["source-save"].tap()
            let closed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: url)
            XCTAssertEqual(XCTWaiter.wait(for: [closed], timeout: 40), .completed)
        }
        XCTAssertTrue(app.buttons["add-source"].waitForExistence(timeout: 12))
        attach(app, name: "guest-second")
        app.buttons["add-source"].tap()
        XCTAssertTrue(app.buttons["guest-site"].waitForExistence(timeout: 8))
        XCTAssertFalse(app.buttons["choose-m3u"].exists)
        attach(app, name: "guest-limit")
        app.buttons["source-cancel"].tap()
        app.navigationBars.buttons.firstMatch.tap()
        app.navigationBars.buttons.firstMatch.tap()
        XCTAssertTrue(app.buttons["vizo-all"].waitForExistence(timeout: 20))
        app.buttons["vizo-settings"].tap()
        app.buttons["vizo-profile"].tap()
        XCTAssertTrue(app.buttons["hub-guest"].waitForExistence(timeout: 8))
        let second = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'hub-guest' AND label CONTAINS 'Гость 2'")).firstMatch
        XCTAssertTrue(second.exists)
        XCTAssertTrue(second.isSelected)
        attach(app, name: "guests-hub")
        app.navigationBars.buttons.firstMatch.tap()
        app.navigationBars.buttons.firstMatch.tap()
        app.buttons["vizo-all"].tap()
        let channel = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'live-' AND identifier CONTAINS '|'")).firstMatch
        XCTAssertTrue(channel.waitForExistence(timeout: 10))
        channel.tap()
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "identifier == 'player-line' AND label CONTAINS '☾'")).firstMatch.waitForExistence(timeout: 15), "Автоматический таймер сна")
        app.buttons["player-close"].tap()
    }

    func testDirectNavigationAndFeaturedChannel() {
        let app = XCUIApplication()
        app.launchArguments = ["-showSport", "YES", "-look.guest", "classic", "-yai-reset"]
        app.launch()
        app.buttons["open-settings"].tap()
        XCTAssertTrue(app.buttons["settings-quick"].waitForExistence(timeout: 10))
        app.buttons["settings-close"].tap()
        enterGuest(app)
        app.buttons["home-sources"].tap()
        XCTAssertTrue(app.buttons["add-source"].waitForExistence(timeout: 8))
        app.navigationBars.buttons.firstMatch.tap()
        app.buttons["load-demo"].tap()
        let heart = app.buttons["home-favorite"].firstMatch
        XCTAssertTrue(heart.waitForExistence(timeout: 20))
        heart.tap()
        app.buttons["quick-favorites"].tap()
        XCTAssertTrue(app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'collection-'")).firstMatch.waitForExistence(timeout: 10))
        attach(app, name: "favorite-content")
        app.navigationBars.buttons.firstMatch.tap()
        app.buttons["home-banner"].firstMatch.tap()
        XCTAssertTrue(app.buttons["player-close"].waitForExistence(timeout: 10))
        app.buttons["player-close"].tap()
    }

    /// Свайп от левого края закрывает экран, а «Спорт» без включения в меню не виден.
    func testEdgeSwipeAndHiddenSport() {
        let app = XCUIApplication()
        app.launchArguments = ["-look.guest", "classic", "-yai-reset"]
        app.launch()
        enterGuest(app)
        XCTAssertTrue(app.buttons["tab-home"].waitForExistence(timeout: 8))
        XCTAssertFalse(app.buttons["tab-sport"].exists)
        app.buttons["home-settings"].tap()
        let close = app.buttons["settings-close"]
        XCTAssertTrue(close.waitForExistence(timeout: 8))
        let edge = app.coordinate(withNormalizedOffset: CGVector(dx: 0.001, dy: 0.5))
        edge.press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.8, dy: 0.5)))
        let gone = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: close)
        XCTAssertEqual(XCTWaiter.wait(for: [gone], timeout: 8), .completed)
    }

    func testHomeShortcuts() {
        let app = startDemo()
        for id in ["quick-favorites","quick-recent","quick-sport","quick-multi"] {
            let item = app.buttons[id]
            let shortcuts = app.scrollViews["quick-sections"].firstMatch
            XCTAssertTrue(shortcuts.waitForExistence(timeout: 8))
            if !shortcuts.isHittable { app.swipeUp() }
            if !item.isHittable { shortcuts.swipeLeft(velocity: .slow) }
            XCTAssertTrue(item.isHittable, id)
            item.tap()
            attach(app, name: id)
            app.navigationBars.buttons.firstMatch.tap()
        }
        app.buttons["home-settings"].tap()
        app.buttons["settings-parental"].tap()
        let pin = app.secureTextFields["settings-pin"]
        XCTAssertTrue(pin.waitForExistence(timeout: 6))
        pin.tap()
        let temporary = String(Int.random(in: 1000...9999))
        pin.typeText(temporary)
        app.buttons["settings-pin-save"].tap()
        let current = app.secureTextFields["settings-current-pin"]
        XCTAssertTrue(current.waitForExistence(timeout: 6))
        current.tap()
        current.typeText(temporary)
        app.buttons["settings-channel-lock"].tap()
        attach(app, name: "channel-lock")
    }

    func testLanguageLabelsAndProfileEditor() {
        for (locale, title) in [("en","Guest"), ("de","Gast"), ("uk","Гість"), ("ru","Гость")] {
            let app = XCUIApplication()
            app.launchArguments = ["-showSport", "YES", "-look.guest", "classic", "-yai-reset"]
            app.launchEnvironment["YAI_TEST_LOCALE"] = locale
            app.launch()
            let guest = app.buttons["profile-guest"]
            XCTAssertTrue(guest.waitForExistence(timeout: 12))
            let visible = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label == %@", title), object: guest)
            XCTAssertEqual(XCTWaiter.wait(for: [visible], timeout: 8), .completed, locale)
            attach(app, name: "profiles-" + locale)
            if locale == "ru" {
                app.buttons["new-profile"].tap()
                let name = app.textFields["new-profile-name"]
                XCTAssertTrue(name.waitForExistence(timeout: 8))
                name.tap()
                name.typeText("Test\n")
                reveal(app.buttons["add-profile"], in: app).tap()
                let made = app.buttons.matching(NSPredicate(format: "label == 'Test'")).firstMatch
                XCTAssertTrue(made.waitForExistence(timeout: 10))
                made.tap()
                app.buttons["home-settings"].tap()
                app.buttons["settings-start"].tap()
                app.buttons["profile-hub"].tap()
                XCTAssertTrue(app.buttons["profile-edit"].waitForExistence(timeout: 8))
                attach(app, name: "profile-hub")
                app.buttons["profile-edit"].tap()
                XCTAssertTrue(app.buttons["profile-save"].waitForExistence(timeout: 8))
                attach(app, name: "profile-edit")
                app.buttons["profile-save"].tap()
                app.navigationBars.buttons.firstMatch.tap()
                app.buttons["settings-profiles"].tap()
                XCTAssertTrue(guest.waitForExistence(timeout: 10))
            }
            app.terminate()
        }
    }

    func testLocalLibraryAndQueue() {
        let app = XCUIApplication()
        app.launchArguments = ["-showSport", "YES", "-look.guest", "classic", "-yai-reset", "-fixture-library"]
        app.launch()
        enterGuest(app)
        app.buttons["home-settings"].tap()
        let library = app.buttons["settings-local"]
        if !library.isHittable { app.swipeUp() }
        library.tap()
        let file = app.buttons["local-file"].firstMatch
        XCTAssertTrue(file.waitForExistence(timeout: 20))
        let add = app.buttons["queue-add"].firstMatch
        add.tap()
        XCTAssertFalse(add.isEnabled)
        attach(app, name: "local-library")
        file.tap()
        XCTAssertTrue(app.buttons["player-close"].waitForExistence(timeout: 15))
        XCTAssertTrue(app.staticTexts["video-ready-VLC"].waitForExistence(timeout: 30))
        XCTAssertTrue(app.descendants(matching: .any)["player-progress"].exists)
        app.buttons["player-close"].tap()
    }

    func testChannelPreviewAndSort() {
        let app = startDemo()
        app.buttons["tab-live"].tap()
        app.buttons["live-sort"].tap()
        let sorted = app.buttons["sort-name"]
        XCTAssertTrue(sorted.waitForExistence(timeout: 6))
        sorted.tap()
        app.buttons["live-category"].tap()
        XCTAssertTrue(app.buttons["category-all"].waitForExistence(timeout: 8))
        app.buttons["category-all"].tap()
        let preview = app.buttons["channel-preview"]
        XCTAssertTrue(preview.waitForExistence(timeout: 10))
        preview.tap()
        XCTAssertTrue(app.buttons["player-close"].waitForExistence(timeout: 10))
        XCTAssertTrue(app.staticTexts["video-ready-AVPlayer"].waitForExistence(timeout: 35))
        XCUIDevice.shared.orientation = .landscapeLeft
        defer { XCUIDevice.shared.orientation = .portrait }
        Thread.sleep(forTimeInterval: 3)
        XCTAssertTrue(app.staticTexts["video-ready-AVPlayer"].waitForExistence(timeout: 35))
        attach(app, name: "player-landscape")
        let title = app.staticTexts["player-title"]
        let original = title.label
        XCTAssertFalse(original.isEmpty)
        app.buttons["player-next"].tap()
        let changed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == true AND label != %@ AND label != ''", original), object: title)
        if XCTWaiter.wait(for: [changed], timeout: 25) != .completed { attach(app, name: "player-next-failed"); XCTFail("Следующий канал не открылся: " + title.label) }
        app.buttons["player-prev"].tap()
        let restored = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == true AND label == %@", original), object: title)
        XCTAssertEqual(XCTWaiter.wait(for: [restored], timeout: 25), .completed)
        XCTAssertTrue(app.staticTexts["video-ready-AVPlayer"].waitForExistence(timeout: 35))
    }

    func testVLCTransportStream() { verifyVideo("ts") }
    func testLegacyTransportStream() { verifyVideo("legacy.ts") }
    func testVLCMatroska() { verifyVideo("mkv") }

    private func verifyVideo(_ ext: String) {
        let app = XCUIApplication()
        XCUIDevice.shared.orientation = .landscapeLeft
        defer { XCUIDevice.shared.orientation = .portrait }
        app.launchArguments = ["-showSport", "YES", "-look.guest", "classic", "-yai-reset", "-fixture-" + ext, "-hold-fixture-frame"]
        app.launch()
        let started = app.staticTexts["fixture-frame-held"].waitForExistence(timeout: 45)
        var image = XCUIScreen.main.screenshot()
        for _ in 0..<8 where !hasColorBars(image) {
            Thread.sleep(forTimeInterval: 0.5)
            image = XCUIScreen.main.screenshot()
        }
        let frame = XCTAttachment(screenshot: image)
        frame.name = "vlc-" + ext
        frame.lifetime = .keepAlways
        add(frame)
        XCTAssertTrue(hasColorBars(image), "Missing fixture colors " + ext)
        XCTAssertTrue(started, "VLC video output and clock " + ext)
        XCTAssertTrue(app.buttons["player-play"].isHittable)
        XCTAssertTrue(app.buttons["player-eq"].waitForExistence(timeout: 8))
        do {
            app.buttons["player-eq"].tap()
            XCTAssertTrue(app.switches["eq-toggle"].waitForExistence(timeout: 5))
            enable(app.switches["eq-toggle"])
            XCTAssertTrue(app.switches["eq-clarity"].waitForExistence(timeout: 6))
            enable(app.switches["eq-clarity"])
            enable(app.switches["eq-compressor"])
            XCTAssertTrue(app.descendants(matching: .any)["eq-profile"].exists)
            if ext == "legacy.ts" { XCTAssertTrue(app.staticTexts["audio-track-active"].waitForExistence(timeout: 10)) }
            attach(app, name: "equalizer-" + ext)
        }
    }

    private func hasColorBars(_ shot: XCUIScreenshot) -> Bool {
        guard let image = shot.image.cgImage else { return false }
        let side = 48
        var rgba = [UInt8](repeating: 0, count: side * side * 4)
        return rgba.withUnsafeMutableBytes { (bytes: UnsafeMutableRawBufferPointer) -> Bool in
            guard let context = CGContext(data: bytes.baseAddress, width: side, height: side,
                bitsPerComponent: 8, bytesPerRow: side * 4, space: CGColorSpaceCreateDeviceRGB(),
                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else { return false }
            context.draw(image, in: CGRect(x: 0, y: 0, width: side, height: side))
            var vivid = 0
            for y in 10..<38 {
                for x in 10..<38 {
                    let i = (side*y + x)*4
                    let r = bytes[i], g = bytes[i+1], b = bytes[i+2]
                    if max(r,g,b) - min(r,g,b) > 85 { vivid += 1 }
                }
            }
            return vivid > 100
        }
    }

    private func enable(_ element: XCUIElement) {
        XCTAssertTrue(element.waitForExistence(timeout: 8))
        for _ in 0..<2 {
            if element.value as? String == "1" { return }
            element.coordinate(withNormalizedOffset: CGVector(dx: 1, dy: 0.5))
                .withOffset(CGVector(dx: -25, dy: 0)).tap()
            let enabled = XCTNSPredicateExpectation(predicate: NSPredicate(format: "value == '1'"), object: element)
            if XCTWaiter.wait(for: [enabled], timeout: 8) == .completed { return }
        }
        XCTFail("Switch stayed off: " + element.identifier)
    }

    func testPadSidebar() {
        defer { XCUIDevice.shared.orientation = .portrait }
        let app = XCUIApplication()
        app.launchArguments = ["-showSport", "YES", "-look.guest", "classic", "-yai-reset"]
        app.launch()
        XCTAssertTrue(app.buttons["profile-guest"].waitForExistence(timeout: 12))
        attach(app, name: "tablet-welcome")
        enterGuest(app)
        turn(.landscapeLeft)
        XCTAssertFalse(app.buttons["tab-home"].exists)
        XCTAssertTrue(app.buttons["side-live"].waitForExistence(timeout: 10))
        openDemo(app, app.buttons["home-banner"].firstMatch)
        attach(app, name: "ipad-home")
        for name in ["live", "guide", "sport", "movies", "sources"] {
            app.buttons["side-" + name].tap()
            attach(app, name: "ipad-" + name)
        }
        app.buttons["add-source"].tap()
        XCTAssertTrue(app.buttons["choose-stalker"].waitForExistence(timeout: 10))
        app.buttons["choose-stalker"].tap()
        XCTAssertTrue(app.textFields["source-mac"].waitForExistence(timeout: 8))
        attach(app, name: "ipad-stalker")
    }

    /// Вход и регистрация открываются с экрана профилей; пустая форма не уходит на сервер.
    func testAccountForms() {
        let app = XCUIApplication()
        app.launchArguments = ["-showSport", "YES", "-yai-reset"]
        app.launch()
        let open = app.buttons["account-tile"]
        XCTAssertTrue(open.waitForExistence(timeout: 15))
        open.tap()
        XCTAssertTrue(app.buttons["account-submit"].waitForExistence(timeout: 8))
        attach(app, name: "account-login")
        app.segmentedControls["account-mode"].buttons.element(boundBy: 1).tap()
        attach(app, name: "account-register")
        app.segmentedControls["account-mode"].buttons.element(boundBy: 0).tap()
        app.buttons["account-forgot"].tap()
        attach(app, name: "account-recover")
    }

    /// Mate на телефоне: выбор канала, меню листом, раздел поверх.
    func testMatePhone() {
        let app = XCUIApplication()
        app.launchArguments = ["-showSport", "YES", "-look.guest", "mate", "-yai-reset"]
        app.launch()
        enterGuest(app)
        openDemo(app, app.buttons["mate-watch"])
        Thread.sleep(forTimeInterval: 3)
        attach(app, name: "mate-phone")
        app.buttons["mate-menu"].tap()
        let sport = app.buttons["mate-line-vizo_sport"]
        XCTAssertTrue(sport.waitForExistence(timeout: 8))
        attach(app, name: "mate-phone-menu")
        app.buttons["mate-line-vizo_remote"].tap()
        XCTAssertTrue(app.segmentedControls["remote-tab"].waitForExistence(timeout: 10))
        app.segmentedControls["remote-tab"].buttons.element(boundBy: 2).tap()
        XCTAssertTrue(app.textFields["adb-host"].waitForExistence(timeout: 8))
        attach(app, name: "remote-apps")
        app.buttons["mate-back"].tap()
        XCTAssertTrue(app.buttons["mate-watch"].waitForExistence(timeout: 10))
    }

    /// Mate живёт на iPad в горизонтали, в вертикали тот же профиль показывает VIZO.
    func testPadMate() { mate(["-noPreview", "YES"], "mate") }

    /// То же с живой картинкой канала.
    func testPadMatePreview() { mate([], "matepv") }

    private func mate(_ extra: [String], _ prefix: String) {
        defer { XCUIDevice.shared.orientation = .portrait }
        let app = XCUIApplication()
        app.launchArguments = ["-showSport", "YES", "-look.guest", "mate", "-yai-reset", "-yai-stalls"] + extra
        app.launch()
        enterGuest(app)
        turn(.landscapeLeft)
        XCTAssertTrue(app.buttons["load-demo"].waitForExistence(timeout: 12))
        attach(app, name: prefix + "-empty")
        let channel = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'live-' AND identifier CONTAINS '|'")).firstMatch
        openDemo(app, channel)
        // Первый канал уже выбран: справа его картинка и программа, просмотр открывает второе касание.
        XCTAssertTrue(app.buttons["mate-watch"].waitForExistence(timeout: 20))
        attach(app, name: prefix + "-live")
        app.buttons["mate-menu"].tap()
        attach(app, name: prefix + "-menu")
    }

    private func attach(_ app: XCUIApplication, name: String) {
        // A successful tap may return while the navigation transition is still on screen.
        Thread.sleep(forTimeInterval: 0.9)
        let shot = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        shot.name = name
        shot.lifetime = .keepAlways
        add(shot)
    }
}

/// Локальный выдуманный плейлист. Наружу не ходит, чужих названий каналов нет.
final class FixtureServer {
    private let listener: NWListener
    private(set) var playlistURL = ""
    private func response(_ path: String) -> String {
        if path.hasSuffix(".xml") {
            let formatter = DateFormatter()
            formatter.locale = Locale(identifier: "en_US_POSIX")
            formatter.timeZone = TimeZone(secondsFromGMT: 0)
            formatter.dateFormat = "yyyyMMddHHmmss Z"
            let begin = formatter.string(from: Date().addingTimeInterval(-1200))
            let end = formatter.string(from: Date().addingTimeInterval(2400))
            let batch = path == "/a.xml" ? 0 : (path == "/b.xml" ? 1 : 2)
            let entries = ((batch*15 + 1)...(batch*15 + 15)).map { i in
                "<programme channel=\"station-\(i)\" start=\"\(begin)\" stop=\"\(end)\"><title>Event \(i)</title></programme>"
            }
            return "<tv>" + entries.joined() + "</tv>"
        }
        let root = playlistURL.replacingOccurrences(of: "/list.m3u", with: "")
        let addresses = ["a.xml","b.xml","c.xml"].map { root + "/" + $0 }.joined(separator: ",")
        var data = "#EXTM3U url-tvg=\"\(addresses)\"\n"
        for i in 1...45 {
            data += "#EXTINF:-1 tvg-id=\"station-\(i)\" group-title=\"Эфир\",Проверочный эфир \(i)\n"
            data += "https://devstreaming-cdn.apple.com/videos/streaming/examples/img_bipbop_adv_example_fmp4/master.m3u8?channel=\(i)\n"
        }
        return data
    }

    init() throws {
        listener = try NWListener(using: .tcp, on: .any)
        let ready = DispatchSemaphore(value: 0)
        listener.stateUpdateHandler = { [weak self] state in
            if case .ready = state, let port = self?.listener.port {
                self?.playlistURL = "http://127.0.0.1:\(port.rawValue)/list.m3u"
                ready.signal()
            }
        }
        listener.newConnectionHandler = { [weak self] connection in
            connection.start(queue: .global())
            connection.receive(minimumIncompleteLength: 1, maximumLength: 64 * 1024) { bytes, _, _, _ in
                let request = String(decoding: bytes ?? Data(), as: UTF8.self)
                let path = request.split(separator: " ").dropFirst().first.map(String.init) ?? "/"
                let content = path.hasSuffix(".xml") ? "application/xml" : "audio/x-mpegurl"
                let payload = Data((self?.response(path) ?? "").utf8)
                var header = "HTTP/1.1 200 OK\r\nContent-Type: \(content)\r\nContent-Length: \(payload.count)\r\nConnection: close\r\n\r\n"
                var data = Data(header.utf8)
                data.append(payload)
                connection.send(content: data, completion: .contentProcessed { _ in connection.cancel() })
            }
        }
        listener.start(queue: .global())
        if ready.wait(timeout: .now() + 5) == .timedOut || playlistURL.isEmpty {
            throw NSError(domain: "FixtureServer", code: 1, userInfo: [NSLocalizedDescriptionKey: "Локальный плейлист не поднялся"])
        }
    }

    func stop() { listener.cancel() }
}
