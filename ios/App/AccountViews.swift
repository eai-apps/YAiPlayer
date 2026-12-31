// Copyright (C) 2026 YAi. All rights reserved.
import SwiftUI

/// Главная кнопка экрана.
struct MainButton: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.font(Onest.headline).foregroundStyle(Theme.onAccent).frame(maxWidth: .infinity, minHeight: 52)
            .background(spectrum, in: RoundedRectangle(cornerRadius: 26, style: .continuous)).opacity(configuration.isPressed ? 0.7 : 1)
    }
}

struct GlassField: View {
    @EnvironmentObject var store: AppStore
    let title: String
    @Binding var text: String
    var secure = false
    var id = ""
    var body: some View {
        Group {
            if secure { SecureField("", text: $text, prompt: hint) } else { TextField("", text: $text, prompt: hint).autocorrectionDisabled().textInputAutocapitalization(.never) }
        }
        .font(Onest.body).foregroundStyle(store.palette.text).padding(.horizontal, 16).frame(minHeight: 54).glass(20)
        .accessibilityLabel(store.t(title)).accessibilityIdentifier(id)
    }
    private var hint: Text { Text(store.t(title)).foregroundColor(store.palette.secondary) }
}

@MainActor private func problem(_ error: Error, _ store: AppStore) -> String {
    let code = (error as? AccountError)?.code ?? "server_error"
    let text = store.t("acc_error_" + code)
    return text.hasPrefix("acc_error_") ? store.t("acc_error_server_error") : text
}

/// Вход, регистрация и восстановление.
struct SignInView: View {
    @EnvironmentObject var store: AppStore
    @EnvironmentObject var account: Account
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    @State private var mode = "login"
    @State private var login = ""
    @State private var password = ""
    @State private var again = ""
    @State private var code = ""
    @State private var busy = false
    @State private var failure: String?
    @State private var recovery: String?
    @State private var reset: Account.TelegramAnswer?
    @State private var waiting: Task<Void, Never>?

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Brand(size: 38).frame(maxWidth: .infinity).padding(.vertical, 8)
                if let recovery { shown(recovery) } else {
                    Picker("", selection: $mode) {
                        Text(store.t("acc_login")).tag("login")
                        Text(store.t("acc_register")).tag("register")
                    }.pickerStyle(.segmented).accessibilityIdentifier("account-mode").opacity(mode == "recover" ? 0.5 : 1)
                    if mode == "recover" { recover } else { form }
                    if let failure { Text(failure).font(Onest.footnote).foregroundStyle(.red).accessibilityIdentifier("account-error") }
                    if waiting != nil {
                        HStack { ProgressView(); Text(store.t("acc_tg_wait")).font(Onest.footnote) }
                        Button(store.t("cancel")) { waiting?.cancel(); waiting = nil }.buttonStyle(GlassChip())
                    }
                    Text(store.t("acc_privacy")).font(Onest.footnote).foregroundStyle(store.palette.secondary)
                }
            }.padding(20).frame(maxWidth: 480).frame(maxWidth: .infinity)
        }
        .scrollDismissesKeyboard(.interactively)
        .foregroundStyle(store.palette.text).background(CanvasBackground())
        .navigationTitle(store.t("acc_title")).navigationBarTitleDisplayMode(.inline)
        .toolbar { if recovery == nil { Button(store.t("cancel")) { dismiss() } } }
        .interactiveDismissDisabled(recovery != nil || busy)
        .onChange(of: mode) { _ in failure = nil }
        .onDisappear { waiting?.cancel() }
    }

    @ViewBuilder private var form: some View {
        GlassField(title: "acc_name", text: $login, id: "account-login").textContentType(.username)
        GlassField(title: "acc_password", text: $password, secure: true, id: "account-password").textContentType(mode == "register" ? .newPassword : .password)
        if mode == "register" {
            GlassField(title: "acc_password_again", text: $again, secure: true, id: "account-password-again").textContentType(.newPassword)
            Text(store.t("acc_rules")).font(Onest.footnote).foregroundStyle(store.palette.secondary)
        }
        Button { run(submit) } label: { if busy { ProgressView().tint(Theme.onAccent) } else { Text(store.t(mode == "register" ? "acc_create" : "acc_enter")) } }
            .buttonStyle(MainButton()).disabled(busy || login.isEmpty || password.isEmpty).accessibilityIdentifier("account-submit")
        if mode == "login" {
            Button { telegram("login") } label: { Label(store.t("acc_tg_login"), systemImage: "paperplane.fill").frame(maxWidth: .infinity) }.buttonStyle(GlassChip()).disabled(busy || waiting != nil)
            Button(store.t("acc_forgot")) { mode = "recover" }.font(Onest.subheadline).foregroundStyle(store.palette.accent).accessibilityIdentifier("account-forgot")
        }
    }

    @ViewBuilder private var recover: some View {
        if let reset {
            Text(store.t("acc_tg_yes", reset.login ?? "")).font(Onest.subheadline)
            GlassField(title: "acc_password_new", text: $password, secure: true).textContentType(.newPassword)
            GlassField(title: "acc_code_optional", text: $code)
            Button(store.t("save")) { run { try await account.resetByTelegram(reset, password: password, recovery: code); finish() } }.buttonStyle(MainButton()).disabled(busy || password.count < 8)
        } else {
            Text(store.t("acc_recover_help")).font(Onest.footnote).foregroundStyle(store.palette.secondary)
            GlassField(title: "acc_name", text: $login).textContentType(.username)
            GlassField(title: "acc_code", text: $code)
            GlassField(title: "acc_password_new", text: $password, secure: true).textContentType(.newPassword)
            Button(store.t("acc_recover")) { run { try await account.recover(login: login, code: code, password: password); finish() } }
                .buttonStyle(MainButton()).disabled(busy || login.isEmpty || code.isEmpty || password.count < 8)
            Button { telegram("recover") } label: { Label(store.t("acc_tg_recover"), systemImage: "paperplane.fill").frame(maxWidth: .infinity) }.buttonStyle(GlassChip()).disabled(waiting != nil)
            Button(store.t("vizo_back")) { mode = "login" }.font(Onest.subheadline).foregroundStyle(store.palette.accent)
        }
    }

    private func shown(_ value: String) -> some View {
        VStack(alignment: .leading, spacing: 14) {
            Text(store.t("acc_code_title")).font(Onest.title3B)
            Text(store.t("acc_code_help")).font(Onest.subheadline).foregroundStyle(store.palette.secondary)
            Text(value).font(.system(.title3, design: .monospaced).weight(.semibold)).textSelection(.enabled).padding(16).frame(maxWidth: .infinity).glass(20).accessibilityIdentifier("recovery-code")
            HStack {
                Button { UIPasteboard.general.string = value } label: { Label(store.t("acc_copy"), systemImage: "doc.on.doc") }
                ShareLink(item: value) { Label(store.t("acc_share"), systemImage: "square.and.arrow.up") }
            }.buttonStyle(GlassChip())
            Button(store.t("acc_code_saved")) { finish() }.buttonStyle(MainButton()).accessibilityIdentifier("recovery-saved")
        }
    }

    private func submit() async throws {
        if mode == "register" {
            guard password == again else { failure = store.t("acc_error_mismatch"); return }
            guard password.count >= 8 else { failure = store.t("acc_error_weak_password"); return }
            recovery = try await account.register(login: login, password: password)
        } else {
            try await account.login(login, password)
            finish()
        }
    }

    private func finish() {
        password = ""
        again = ""
        dismiss()
    }

    private func run(_ work: @escaping () async throws -> Void) {
        busy = true
        failure = nil
        Task { do { try await work() } catch { failure = problem(error, store) }; busy = false }
    }

    private func telegram(_ purpose: String) {
        failure = nil
        waiting = Task {
            do {
                let request = try await account.telegram(purpose)
                openURL(request.link)
                let answer = try await account.wait(request, purpose: purpose)
                if answer.status != "ok" { failure = store.t(answer.status == "denied" ? "acc_tg_denied" : "acc_tg_expired") }
                else if purpose == "login" { finish() } else { reset = answer }
            } catch is CancellationError {} catch { failure = problem(error, store) }
            waiting = nil
        }
    }
}

/// «Ваш аккаунт»: профили внутри, источники, устройства и безопасность.
struct AccountView: View {
    @EnvironmentObject var store: AppStore
    @EnvironmentObject var account: Account
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    var choose: ((Profile) -> Void)? = nil
    @AppStorage("syncSettings") private var syncSettings = false
    @State private var adding = false
    @State private var name = ""
    @State private var pairing = false
    @State private var code = ""
    @State private var notice: String?
    @State private var linked: String?
    @State private var leaving = false
    @State private var deleting = false
    @State private var password = ""
    @State private var unlocking = false
    @State private var secret = ""
    @State private var byCode = false
    @State private var asking = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                HStack(spacing: 14) {
                    AppMark(size: 48)
                    VStack(alignment: .leading, spacing: 3) {
                        Text(account.session?.login ?? "").font(Onest.title3B)
                        Text(state).font(Onest.caption).foregroundStyle(store.palette.secondary).accessibilityIdentifier("account-state")
                    }
                    Spacer()
                    if account.syncing { ProgressView() } else {
                        Button { Task { await account.sync() } } label: { GlassIcon(symbol: "arrow.triangle.2.circlepath") }.accessibilityLabel(store.t("acc_sync"))
                    }
                }
                if !account.unlocked { locked }
                Toggle(isOn: Binding(get: { syncSettings }, set: { on in
                    syncSettings = on
                    UserDefaults.standard.removeObject(forKey: "settingsLast")
                    if on { account.changed() }
                })) { VStack(alignment: .leading, spacing: 3) { Text(store.t("acc_settings")).font(Onest.subheadlineB); Text(store.t("acc_settings_help")).font(Onest.caption).foregroundStyle(store.palette.secondary) } }
                    .tint(store.palette.accent).padding(16).glass(22).accessibilityIdentifier("account-settings-sync")
                ForEach(account.requests) { request in
                    VStack(alignment: .leading, spacing: 8) {
                        Text(store.t("acc_key_asks", request.name)).font(Onest.subheadline)
                        Button(store.t("acc_allow")) { act { try await account.grant(request) } }.buttonStyle(GlassChip())
                    }.padding(16).frame(maxWidth: .infinity, alignment: .leading).glass(22)
                }
                title("profiles")
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 104), spacing: 12)], spacing: 16) {
                    ForEach(store.accountProfiles) { profile in
                        Button { if let choose { choose(profile) } else { store.select(profile); dismiss() } } label: {
                            VStack(spacing: 7) {
                                ProfileAvatar(profile: profile, size: 76)
                                Text(profile.name).font(Onest.subheadlineB).lineLimit(1)
                                Text(sources(profile)).font(Onest.caption2).foregroundStyle(store.palette.secondary).lineLimit(1)
                            }.frame(maxWidth: .infinity)
                        }.accessibilityIdentifier("account-profile")
                    }
                    Button { name = ""; adding = true } label: {
                        VStack(spacing: 7) {
                            Image(systemName: "plus").font(.system(size: 26)).frame(width: 76, height: 76).glass(38)
                            Text(store.t("acc_subprofile")).font(Onest.subheadlineB)
                        }.frame(maxWidth: .infinity)
                    }.accessibilityIdentifier("account-add-profile")
                }.buttonStyle(.plain)
                Text(store.t("acc_subprofile_help")).font(Onest.footnote).foregroundStyle(store.palette.secondary)

                title("acc_devices")
                row("tv", "acc_pair") { code = ""; pairing = true }
                NavigationLink { DevicesView().environmentObject(store).environmentObject(account) } label: { GlassRow(symbol: "laptopcomputer.and.iphone", title: store.t("acc_devices")) }.buttonStyle(.plain)
                title("acc_safety")
                if let linked {
                    row("paperplane.fill", "Telegram", linked) { act { try await account.unlinkTelegram(); self.linked = nil } }
                } else { row("paperplane", "acc_tg_link") { link() } }
                NavigationLink { PasswordView().environmentObject(store).environmentObject(account) } label: { GlassRow(symbol: "key", title: store.t("acc_password_change")) }.buttonStyle(.plain)
                row("globe", "acc_site") { if let url = URL(string: YaiRoutes.site) { openURL(url) } }
                row("rectangle.portrait.and.arrow.right", "acc_leave") { leaving = true }.accessibilityIdentifier("account-leave")
                Button(store.t("acc_delete"), role: .destructive) { password = ""; deleting = true }.font(Onest.footnote).padding(.top, 8)
            }.padding(20).frame(maxWidth: 680).frame(maxWidth: .infinity)
        }
        .foregroundStyle(store.palette.text).background(CanvasBackground())
        .navigationTitle(store.t("acc_yours")).navigationBarTitleDisplayMode(.inline)
        .task { linked = await account.telegramLabel(); await account.sync() }
        .onChange(of: account.session == nil) { gone in if gone { dismiss() } }
        .alert(store.t("acc_subprofile"), isPresented: $adding) {
            TextField(store.t("name"), text: $name)
            Button(store.t("save")) { let value = name; act { try await account.createProfile(value) } }
            Button(store.t("cancel"), role: .cancel) {}
        }
        .alert(store.t("acc_pair"), isPresented: $pairing) {
            TextField("ABC-123", text: $code).textInputAutocapitalization(.characters)
            Button(store.t("acc_allow")) { let value = code; act { let device = try await account.confirm(code: value); notice = store.t("acc_pair_done", device) } }
            Button(store.t("cancel"), role: .cancel) {}
        } message: { Text(store.t("acc_pair_help")) }
        .alert(store.t(byCode ? "acc_code" : "acc_password"), isPresented: $unlocking) {
            SecureField(store.t(byCode ? "acc_code" : "acc_password"), text: $secret)
            Button(store.t("check")) { let value = secret, recovery = byCode; secret = ""; act { if try await !account.unlock(value, recovery: recovery) { notice = store.t(recovery ? "acc_error_bad_recovery_code" : "acc_error_bad_login") } } }
            Button(store.t("cancel"), role: .cancel) { secret = "" }
        }
        .confirmationDialog(store.t("acc_leave_question"), isPresented: $leaving, titleVisibility: .visible) {
            Button(store.t("acc_leave"), role: .destructive) { Task { await account.signOut() } }
        }
        .alert(store.t("acc_delete"), isPresented: $deleting) {
            SecureField(store.t("acc_password"), text: $password)
            Button(store.t("delete"), role: .destructive) { let value = password; password = ""; act { try await account.deleteAccount(password: value) } }
            Button(store.t("cancel"), role: .cancel) { password = "" }
        } message: { Text(store.t("acc_delete_help")) }
        .alert("YAiPlayer", isPresented: Binding(get: { notice != nil }, set: { if !$0 { notice = nil } })) { Button("OK") {} } message: { Text(notice ?? "") }
    }

    private var state: String {
        if let error = account.lastError { return problem(AccountError(code: error), store) }
        let road = account.route.flatMap { $0 > 0 ? store.t("acc_relay", String($0)) : nil }
        let time = account.lastSync.map { store.t("updated_at", $0.shown(date: .omitted, time: .shortened)) }
        return [time ?? store.t("acc_syncing"), road].compactMap { $0 }.joined(separator: " · ")
    }

    private func sources(_ profile: Profile) -> String {
        let picks = Set(profile.picks ?? [])
        let names = store.sources.filter { $0.profileId == profile.id || picks.contains($0.id) }.map(\.name)
        return names.isEmpty ? store.t("w_no_playlist") : names.joined(separator: ", ")
    }

    private var locked: some View {
        VStack(alignment: .leading, spacing: 10) {
            Label(store.t("acc_locked"), systemImage: "lock.fill").font(Onest.headline)
            Text(store.t("acc_locked_help")).font(Onest.footnote).foregroundStyle(store.palette.secondary)
            FlowLayout(spacing: 8) {
                Button(store.t("acc_password")) { byCode = false; unlocking = true }
                Button(store.t("acc_code")) { byCode = true; unlocking = true }
                Button { asking = true; act { if try await !account.askOtherDevice() { notice = store.t("acc_tg_expired") }; asking = false } } label: { if asking { ProgressView() } else { Text(store.t("acc_ask_device")) } }.disabled(asking)
            }.buttonStyle(GlassChip())
        }.padding(16).frame(maxWidth: .infinity, alignment: .leading).glass(22).neon(true, 22)
    }

    private func title(_ key: String) -> some View { Text(store.t(key)).font(Onest.headline).foregroundStyle(store.palette.accent).padding(.top, 8) }
    private func row(_ symbol: String, _ title: String, _ value: String? = nil, run: @escaping () -> Void) -> some View {
        Button(action: run) { GlassRow(symbol: symbol, title: store.t(title), value: value) }.buttonStyle(.plain)
    }

    private func act(_ work: @escaping () async throws -> Void) {
        Task { do { try await work() } catch is CancellationError {} catch { notice = problem(error, store) }; asking = false }
    }

    private func link() {
        act {
            let request = try await account.telegram("link")
            openURL(request.link)
            let answer = try await account.wait(request, purpose: "link")
            if answer.status == "ok" { linked = answer.label ?? "Telegram" } else { notice = store.t(answer.status == "denied" ? "acc_tg_denied" : "acc_tg_expired") }
        }
    }
}

struct DevicesView: View {
    @EnvironmentObject var store: AppStore
    @EnvironmentObject var account: Account
    @State private var list: [Account.Device] = []
    @State private var failure: String?
    @State private var ready = false
    var body: some View {
        ScrollView {
            VStack(spacing: 10) {
                if !ready { ProgressView() }
                if let failure { Text(failure).foregroundStyle(.red) }
                ForEach(list) { device in
                    HStack(spacing: 12) {
                        Image(systemName: device.kind == "tv" ? "tv" : device.kind == "web" ? "globe" : "iphone").frame(width: 30).foregroundStyle(store.palette.accent)
                        VStack(alignment: .leading) {
                            Text(device.name).font(Onest.headline)
                            Text(device.current ? store.t("acc_this_device") : device.seen.shown(date: .numeric, time: .shortened)).font(Onest.caption).foregroundStyle(store.palette.secondary)
                        }
                        Spacer()
                        if !device.current {
                            Button(store.t("acc_off")) { Task { do { try await account.dropDevice(device); await load() } catch { failure = problem(error, store) } } }.buttonStyle(GlassChip())
                        }
                    }.padding(14).glass(20)
                }
            }.padding(20).frame(maxWidth: 680).frame(maxWidth: .infinity)
        }
        .foregroundStyle(store.palette.text).background(CanvasBackground()).navigationTitle(store.t("acc_devices")).navigationBarTitleDisplayMode(.inline)
        .task { await load() }
    }
    private func load() async {
        do { list = try await account.devices(); failure = nil } catch { failure = problem(error, store) }
        ready = true
    }
}

private struct PasswordView: View {
    @EnvironmentObject var store: AppStore
    @EnvironmentObject var account: Account
    @Environment(\.dismiss) private var dismiss
    @State private var old = ""
    @State private var new = ""
    @State private var again = ""
    @State private var failure: String?
    @State private var busy = false
    var body: some View {
        ScrollView {
            VStack(spacing: 14) {
                GlassField(title: "acc_password_old", text: $old, secure: true).textContentType(.password)
                GlassField(title: "acc_password_new", text: $new, secure: true).textContentType(.newPassword)
                GlassField(title: "acc_password_again", text: $again, secure: true).textContentType(.newPassword)
                if let failure { Text(failure).font(Onest.footnote).foregroundStyle(.red) }
                Button(store.t("save")) {
                    guard new == again else { failure = store.t("acc_error_mismatch"); return }
                    busy = true
                    Task { do { try await account.changePassword(old: old, new: new); dismiss() } catch { failure = problem(error, store) }; busy = false }
                }.buttonStyle(MainButton()).disabled(busy || old.isEmpty || new.count < 8)
            }.padding(20).frame(maxWidth: 480).frame(maxWidth: .infinity)
        }.background(CanvasBackground()).navigationTitle(store.t("acc_password_change")).navigationBarTitleDisplayMode(.inline)
    }
}

/// Какие плейлисты аккаунта показывает этот подпрофиль.
struct PicksView: View {
    @EnvironmentObject var store: AppStore
    @EnvironmentObject var account: Account
    let profile: Profile
    var body: some View {
        let picks = store.profiles.first { $0.id == profile.id }?.picks ?? []
        let owners = Set(store.accountProfiles.map(\.id)).subtracting([profile.id])
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                Text(store.t("acc_picks_help")).font(Onest.footnote).foregroundStyle(store.palette.secondary)
                ForEach(store.sources.filter { owners.contains($0.profileId) }) { source in
                    Toggle(isOn: Binding(get: { picks.contains(source.id) }, set: { on in
                        let next = on ? picks + [source.id] : picks.filter { $0 != source.id }
                        Task { await account.setPicks(profile, next) }
                    })) { Text(source.name).font(Onest.headline) }.tint(store.palette.accent).padding(16).glass(20)
                }
            }.padding(20).frame(maxWidth: 680, alignment: .leading).frame(maxWidth: .infinity)
        }.foregroundStyle(store.palette.text).background(CanvasBackground()).navigationTitle(store.t("acc_picks")).navigationBarTitleDisplayMode(.inline)
    }
}
