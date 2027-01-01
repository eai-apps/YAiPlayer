// Copyright (C) 2026 YAi. All rights reserved.
import SwiftUI
import UserNotifications

/// Программа одного канала: прошлые дни, сегодня и дальше.
struct StationSchedule: View {
    @EnvironmentObject var store: AppStore
    let channel: ChannelItem
    var playPreview: (() -> Void)? = nil
    @Environment(\.dismiss) private var dismiss
    @AppStorage("remindBefore") private var remindBefore = 0
    @State private var archive = false
    @State private var reminders = Set<String>()
    @State private var notice = false
    @State private var items = [ProgrammeItem]()
    @State private var reading = true
    @State private var placed = false

    private struct Day: Identifiable { let id: Date; let items: [ProgrammeItem] }

    var body: some View {
        let now = Date().timeIntervalSince1970
        let shown = archive ? items.filter { $0.stop < now } : items
        let days = Dictionary(grouping: shown) { Calendar.current.startOfDay(for: Date(timeIntervalSince1970: $0.start)) }
            .map { Day(id: $0.key, items: $0.value) }.sorted { $0.id < $1.id }
        VStack {
            if store.shell != "classic", let playPreview { OnAirPreview(channel: channel, playPreview: playPreview) }
            Picker(store.t("guide"), selection: $archive) {
                Text(store.t(store.shell != "classic" ? "live" : "guide")).tag(false)
                if channel.catchup { Text(store.t("archive")).tag(true) }
            }.pickerStyle(.segmented).padding(.horizontal).accessibilityIdentifier("station-mode")
            if shown.isEmpty { if reading { ProgressView().padding() } else { Text(store.t("tv_no_programme")).foregroundStyle(store.palette.secondary).padding() } }
            ScrollViewReader { proxy in
                List {
                    ForEach(days) { day in
                        Text(day.id.formatted(.dateTime.weekday(.wide).day().month(.wide).locale(Locale(identifier: store.language))))
                            .font(Onest.title3).foregroundStyle(VizoStyle.mint).accessibilityAddTraits(.isHeader).accessibilityIdentifier("schedule-day")
                            .listRowBackground(Color.clear).listRowSeparator(.hidden)
                        ForEach(day.items) { event in row(event, now) }
                    }
                }.listStyle(.plain).scrollContentBackground(.hidden)
                    .onChange(of: items.count) { _ in place(proxy, last: false) }
                    .onChange(of: archive) { past in place(proxy, last: past, force: true) }
            }
        }
        .background { if store.shell != "classic" { store.palette.bg.ignoresSafeArea() } else { CanvasBackground() } }
        .navigationTitle(channel.name).navigationBarTitleDisplayMode(.inline)
        .backSwipe { dismiss() }
        .toolbar { Button(store.t("look_close")) { dismiss() }.accessibilityIdentifier("schedule-close") }
        .alert(store.t("remind"), isPresented: $notice) { Button("OK") {} } message: { Text(store.t("notificationError")) }
        .task {
            let requests = await UNUserNotificationCenter.current().pendingNotificationRequests()
            reminders = Set(requests.map(\.identifier))
        }
        .task(id: store.guideRevision) {
            items = await store.schedule(channel)
            reading = false
            // У порталов прошлые дни приходят отдельно, когда открыли программу канала.
            if await store.loadPast(channel), !Task.isCancelled { items = await store.schedule(channel) }
        }
    }

    private func row(_ event: ProgrammeItem, _ now: Double) -> some View {
        let live = event.start <= now && now < event.stop
        return HStack {
            Button {
                dismiss()
                Task {
                    try? await Task.sleep(nanoseconds: 420_000_000)
                    store.openChannel(channel, programme: event.stop <= now ? event : nil)
                }
            } label: {
                HStack(alignment: .top, spacing: 12) {
                    Text(Date(timeIntervalSince1970: event.start).shown(date: .omitted, time: .shortened)).font(Onest.subheadlineB.monospacedDigit())
                        .foregroundStyle(live ? VizoStyle.mint : store.palette.secondary).frame(width: 58, alignment: .leading)
                    VStack(alignment: .leading, spacing: 5) {
                        Text(event.title).font(live ? Onest.headline : Onest.body)
                        if !event.detail.isEmpty { Text(event.detail).font(Onest.caption).foregroundStyle(store.palette.secondary).lineLimit(live ? 6 : 2) }
                    }
                }.frame(maxWidth: .infinity, alignment: .leading).contentShape(Rectangle())
            }.buttonStyle(.plain).disabled(event.start > now || (event.stop <= now && !channel.catchup))
                .opacity(event.stop <= now && !channel.catchup ? 0.55 : 1)
            if event.stop <= now && channel.catchup { Image(systemName: "clock.arrow.circlepath").foregroundStyle(VizoStyle.mint).accessibilityLabel(store.t("archive")) }
            if event.start > now {
                Button { schedule(event) } label: {
                    Image(systemName: reminders.contains(event.id) ? "bell.fill" : "bell").frame(width: 40, height: 40)
                }.buttonStyle(.borderless).accessibilityLabel(store.t("remind"))
            }
        }.id(event.id)
            .listRowBackground(RoundedRectangle(cornerRadius: 16).fill(live ? store.palette.accent.opacity(0.16) : Color.clear))
            .listRowSeparator(.hidden)
    }

    /// Один раз встаём на текущую передачу: догруженные прошлые дни не должны сбивать место.
    private func place(_ proxy: ScrollViewProxy, last: Bool, force: Bool = false) {
        guard force || !placed || !archive, !items.isEmpty else { return }
        placed = true
        let now = Date().timeIntervalSince1970
        guard let target = last ? items.last(where: { $0.stop < now }) : items.last(where: { $0.start <= now }) ?? items.first else { return }
        DispatchQueue.main.async { proxy.scrollTo(target.id, anchor: .center) }
    }

    private func schedule(_ event: ProgrammeItem) {
        let center = UNUserNotificationCenter.current()
        if reminders.remove(event.id) != nil {
            center.removePendingNotificationRequests(withIdentifiers: [event.id])
            return
        }
        Task {
            do {
                guard try await center.requestAuthorization(options: [.alert, .sound]) else { notice = true; return }
                let message = UNMutableNotificationContent()
                message.title = channel.name
                message.body = Date(timeIntervalSince1970: event.start).shown(date: .omitted, time: .shortened) + " · " + event.title
                message.sound = .default
                message.userInfo = ["channel": channel.id, "profile": store.currentProfile?.id ?? ""]
                let seconds = max(2, event.start - Double(remindBefore) * 60 - Date().timeIntervalSince1970)
                let trigger = UNTimeIntervalNotificationTrigger(timeInterval: seconds, repeats: false)
                try await center.add(UNNotificationRequest(identifier: event.id, content: message, trigger: trigger))
                reminders.insert(event.id)
            } catch { notice = true }
        }
    }
}

/// Нажали на напоминание — открываем канал.
final class ReminderCenter: NSObject, UNUserNotificationCenterDelegate, ObservableObject {
    static let shared = ReminderCenter()
    @Published var target: [String: String]?

    func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification,
                                withCompletionHandler done: @escaping (UNNotificationPresentationOptions) -> Void) { done([.banner, .sound]) }

    func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse,
                                withCompletionHandler done: @escaping () -> Void) {
        let info = response.notification.request.content.userInfo
        if let channel = info["channel"] as? String {
            DispatchQueue.main.async { self.target = ["channel": channel, "profile": info["profile"] as? String ?? ""] }
        }
        done()
    }
}

struct CoverageView: View {
    @EnvironmentObject var store: AppStore
    @State private var missing: [ChannelItem] = []
    @State private var total = 0
    @State private var editing: SourceRecord?
    @State private var query = ""

    var body: some View {
        List {
            Text(store.t("events") + " · " + String(store.guideCount))
            Section(store.t("guideGaps") + " · " + String(missing.count) + "/" + String(total)) {
                ForEach(missing.filter { query.isEmpty || $0.name.matchesQuery(query) }) { item in
                    VStack(alignment: .leading) {
                        NavigationLink(item.name) { StationSchedule(channel: item) }
                        if let source = store.source(of: item.id) {
                            Button(store.t("guideSuggestions")) { editing = source }.buttonStyle(.borderless)
                        }
                    }
                }
            }
        }
        .scrollContentBackground(.hidden).background(CanvasBackground())
        .searchable(text: $query)
        .navigationTitle(store.t("guideCoverage")).navigationBarTitleDisplayMode(.inline)
        .fullScreenCover(item: $editing, onDismiss: { store.clearVerification() }) { source in SourceEditor(source: source) { editing = nil }.environmentObject(store) }
        .task(id: store.guideRevision) {
            let channels = store.visibleChannels()
            let index = store.guideIndex
            missing = await Task.detached {
                let now = Date().timeIntervalSince1970
                return channels.filter { ch in !(index[ch.id] ?? []).contains { $0.start <= now && now < $0.stop } }
            }.value
            total = channels.count
        }
    }
}

struct WeekPlan: View {
    @EnvironmentObject var store: AppStore
    @Environment(\.locale) private var locale
    @State private var date = Date()
    @State private var day = Calendar.current.component(.weekday,from: Date()) - 1
    private var names: [String] {
        var calendar = Calendar.current
        calendar.locale = locale
        return calendar.weekdaySymbols
    }

    var body: some View {
        let calendar = Calendar.current
        let key = day * 1440 + calendar.component(.hour,from: date) * 60 + calendar.component(.minute,from: date)
        List {
            Picker(store.t("guideWeek"),selection: $day) {
                ForEach(0..<7,id: \.self) { i in Text(names[i]).tag(i) }
            }
            DatePicker(store.t("guideNewTime"),selection: $date,displayedComponents: .hourAndMinute)
            Button(store.t("add")) { store.weekSlots.append(key); store.weekSlots.sort() }
                .disabled(store.weekSlots.contains(key))
            ForEach(store.weekSlots,id: \.self) { slot in
                HStack {
                    Text(names[slot / 1440])
                    Spacer()
                    Text(String(format: "%02d:%02d",(slot % 1440) / 60,slot % 60)).monospacedDigit()
                }
            }.onDelete { store.weekSlots.remove(atOffsets: $0) }
            Text(store.t("refreshForeground")).font(Onest.footnote)
        }.scrollContentBackground(.hidden).background(CanvasBackground()).navigationTitle(store.t("guideWeek"))
    }
}
