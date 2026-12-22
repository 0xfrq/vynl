import SwiftUI

private let green = Color(red: 0.118, green: 0.843, blue: 0.376)
private let charcoal = Color(white: 0.07)
private let tr = Core.tr

@main
struct VynlApp: App {
    @StateObject var player = Playback()
    var body: some Scene {
        WindowGroup {
            LibraryView()
                .environmentObject(player)
                .preferredColorScheme(.dark)
                .tint(green)
        }
    }
}

struct Cover: View {
    let song: Song
    let size: CGFloat
    var body: some View {
        AsyncImage(url: URL(string: song.art)) { image in
            image.resizable().scaledToFill()
        } placeholder: {
            ZStack {
                Color(white: 0.17)
                Image(systemName: "opticaldisc").font(.title).foregroundStyle(green)
            }
        }
        .frame(width: size, height: size)
        .clipShape(RoundedRectangle(cornerRadius: 5))
        .accessibilityHidden(true)
    }
}

struct LibraryView: View {
    @EnvironmentObject var player: Playback
    @State private var tab = "home"
    @State private var filter = "all"
    @State private var query = ""
    @State private var submitted = ""
    @State private var home: [Song] = []
    @State private var results: [Song] = []
    @State private var failed = false
    @State private var busy = false
    @State private var settings = false
    @State private var expanded = false
    @State private var attempt = 0
    @AppStorage("saver") private var saver = false
    private let tabs = ["home", "search", "library"]
    private let icons = ["house", "magnifyingglass", "books.vertical"]

    var body: some View {
        VStack(spacing: 0) {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 14) {
                    HStack(spacing: 12) {
                        Text(String(tr("app-name").prefix(1))).bold().foregroundStyle(.black)
                            .frame(width: 34, height: 34).background(green, in: Circle())
                        Text(tr(tab == "home" ? "app-name" : tab)).font(.title.bold())
                        Spacer()
                        Button { settings = true } label: {
                            Image(systemName: "gearshape").font(.title2).frame(width: 44, height: 44)
                        }.accessibilityLabel(tr("settings"))
                    }
                    if tab == "home" { homeView }
                    if tab == "search" {
                        HStack {
                            Image(systemName: "magnifyingglass")
                            TextField(tr("search"), text: $query)
                                .autocorrectionDisabled().submitLabel(.search)
                                .onSubmit { submitted = query.trimmingCharacters(in: .whitespacesAndNewlines); attempt += 1 }
                            if !query.isEmpty {
                                Button { query = ""; submitted = "" } label: {
                                    Image(systemName: "xmark").frame(width: 44, height: 44)
                                }.accessibilityLabel(tr("clear"))
                            }
                        }.environment(\.colorScheme,.light).foregroundStyle(.black)
                            .padding(.horizontal,12).frame(minHeight: 50).background(.white, in: RoundedRectangle(cornerRadius: 5))
                        if submitted.isEmpty { collection("history", player.history) }
                        else { status; songList(results) }
                    }
                    if tab == "library" {
                        collection("favorites",player.liked)
                        collection("history",player.history)
                    }
                }.padding(16)
            }.scrollDismissesKeyboard(.interactively)
            if let song = player.song { mini(song) }
            HStack {
                ForEach(tabs.indices, id: \.self) { i in
                    Button {
                        tab = tabs[i]
                        filter = "all"
                    } label: {
                        VStack(spacing: 5) {
                            Image(systemName: icons[i]).font(.title3)
                                .symbolVariant(tab == tabs[i] ? .fill : .none)
                            Text(tr(tabs[i])).font(.caption2.bold())
                        }.foregroundStyle(tab == tabs[i] ? Color.white : Color.secondary)
                            .frame(maxWidth: .infinity, minHeight: 54)
                    }
                }
            }.background(.black)
        }
        .background(charcoal.ignoresSafeArea())
        .foregroundStyle(.white).buttonStyle(.plain)
        .task(id: "\(tab)/\(submitted)/\(attempt)") { await load() }
        .sheet(isPresented: $settings) {
            NavigationStack {
                Form { Toggle(tr("saver"),isOn: $saver) }
                    .navigationTitle(tr("settings"))
                    .toolbar { Button(tr("close")) { settings = false } }
            }.presentationDetents([.medium])
        }
        .sheet(isPresented: $expanded) { PlayerView() }
        .alert(tr(player.error ?? "error"), isPresented: Binding(get: { player.error != nil },set: { if !$0 { player.error = nil } })) {
            Button(tr("close")) { player.error = nil }
        }
    }

    @MainActor private func load() async {
        failed = false
        busy = false
        if tab == "library" || (tab == "home" && !home.isEmpty) || (tab == "search" && submitted.isEmpty) { return }
        busy = true
        results = []
        do {
            let isHome = tab == "home"
            var data = try await Music.shared.browse(isHome ? "home:" : "search:" + submitted)
            if isHome && data.isEmpty { data = try await Music.shared.browse("search:Top hits") }
            guard !Task.isCancelled else { return }
            if isHome { home = data } else { results = data }
        } catch {
            guard !Task.isCancelled else { return }
            failed = true
        }
        busy = false
    }

    @ViewBuilder private var status: some View {
        if busy { ProgressView(tr("loading")) }
        else if failed || (tab == "home" ? home : results).isEmpty {
            Text(tr(failed ? "offline" : tab == "home" ? "no-home" : "empty")).foregroundStyle(.secondary)
            Button(tr("retry")) { attempt += 1 }.foregroundStyle(green).frame(minHeight: 44)
        }
    }

    @ViewBuilder private var homeView: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack {
                ForEach(["all","favorites","history"], id: \.self) { key in
                    Button { filter = key } label: {
                        Text(tr(key)).font(.subheadline).padding(.horizontal,14).padding(.vertical,8)
                            .foregroundStyle(filter == key ? Color.black : Color.white)
                            .background(filter == key ? green : Color(white:0.16),in: Capsule())
                    }.frame(minHeight: 44)
                }
            }
        }
        if filter == "all" {
            let grid = Array((player.history + home).prefix(8))
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 145))],spacing: 8) {
                ForEach(grid.indices,id: \.self) { i in
                    Button { player.play(grid,i) } label: {
                        HStack(spacing: 8) {
                            Cover(song: grid[i], size: 53)
                            Text(grid[i].title).font(.footnote.bold()).lineLimit(2).multilineTextAlignment(.leading)
                            Spacer(minLength: 2)
                        }.background(Color(white: 0.16), in: RoundedRectangle(cornerRadius: 5))
                    }
                }
            }
            status
            if !home.isEmpty {
                Text(tr("discover")).font(.title2.bold())
                ScrollView(.horizontal,showsIndicators: false) {
                    LazyHStack(alignment: .top,spacing: 12) {
                        ForEach(Array(home.indices.dropFirst(min(8,home.count/2))),id: \.self) { i in
                            Button { player.play(home,i) } label: {
                                VStack(alignment:.leading) {
                                    Cover(song: home[i], size: 148)
                                    Text(home[i].title).font(.subheadline.bold()).lineLimit(1)
                                    Text(home[i].artist).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                                }.frame(width: 148)
                            }
                        }
                    }
                }
                Text(tr("quick")).font(.title2.bold())
                songList(home)
            }
        } else { collection(filter, filter == "history" ? player.history : player.liked) }
    }

    @ViewBuilder private func collection(_ key: String,_ songs: [Song]) -> some View {
        Text(tr(key)).font(.title2.bold())
        if songs.isEmpty { Text(tr(key == "history" ? "empty-history" : "empty-liked")).foregroundStyle(.secondary) }
        else { songList(songs) }
    }

    private func songList(_ songs: [Song]) -> some View {
        ForEach(songs.indices,id: \.self) { i in
            let track = songs[i]
            HStack {
                Button { player.play(songs,i) } label: {
                    HStack {
                        Cover(song: track, size: 52)
                        credit(track).foregroundStyle(track.id == player.song?.id ? green : .white)
                        Spacer()
                    }.contentShape(Rectangle())
                }
                Favorite(song: track)
            }
        }
    }

    private func credit(_ song: Song) -> some View {
        VStack(alignment: .leading,spacing: 4) {
            Text(song.title).font(.subheadline.bold())
            Text(song.artist).font(.footnote).foregroundStyle(.secondary)
        }.lineLimit(1)
    }

    private func mini(_ song: Song) -> some View {
        HStack {
            Button { expanded = true } label: {
                HStack { Cover(song: song,size: 43); credit(song); Spacer() }.contentShape(Rectangle())
            }
            Favorite(song: song)
            Button { player.toggle() } label: {
                Image(systemName: player.playing ? "pause.fill" : "play.fill").font(.title2).frame(width: 44,height: 44)
            }.accessibilityLabel(tr(player.playing ? "pause" : "play"))
        }.padding(7).background(Color(white: 0.2), in: RoundedRectangle(cornerRadius: 6))
            .padding(.horizontal,8)
            .gesture(DragGesture().onEnded { if $0.translation.height < -36 { expanded = true } })
    }
}

struct Favorite: View {
    let song: Song
    @EnvironmentObject var player: Playback
    var body: some View {
        let liked = player.liked.contains { $0.id == song.id }
        Button { player.toggleLike(song) } label: {
            Image(systemName: liked ? "checkmark.circle.fill" : "plus.circle")
                .font(.title2).foregroundStyle(liked ? green : .white).frame(width: 44,height: 44)
        }.accessibilityLabel(tr(liked ? "unlike" : "like"))
    }
}

struct PlayerView: View {
    @EnvironmentObject var player: Playback
    @Environment(\.dismiss) var dismiss
    @State private var showQueue = false
    private func clock(_ t: Double) -> String {
        String(format: "%d:%02d",Int(t)/60,Int(t)%60)
    }
    var body: some View {
        GeometryReader { viewport in
            if let song = player.song {
                ScrollView {
                    VStack(spacing: 20) {
                        HStack {
                            control("chevron.down","back") { dismiss() }
                            Spacer()
                            Text(tr(player.loading ? "loading" : "now")).font(.subheadline.bold())
                            Spacer()
                            control("list.bullet","queue") { showQueue = true }
                        }
                        Cover(song: song, size: min(viewport.size.width-52,viewport.size.height * 0.48))
                        HStack {
                            VStack(alignment: .leading,spacing: 4) {
                                Text(song.title).font(.title2.bold()).lineLimit(2)
                                Text(song.artist).foregroundStyle(.secondary)
                            }
                            Spacer()
                            Favorite(song: song)
                        }
                        VStack {
                            Slider(value: Binding(get: { min(player.position,player.duration) }, set: player.seek),
                                   in: 0...max(1,player.duration)).tint(.white).accessibilityLabel(tr("seek"))
                            HStack { Text(clock(player.position)); Spacer(); Text(clock(player.duration)) }
                                .font(.caption).foregroundStyle(.secondary)
                        }
                        HStack(spacing: 3) {
                            control("shuffle","shuffle") { player.shuffle.toggle() }.foregroundStyle(player.shuffle ? green : .white)
                            Spacer()
                            control("backward.end.fill","previous") { player.step(-1) }
                            Spacer()
                            Button { player.toggle() } label: {
                                Image(systemName: player.playing ? "pause.circle.fill" : "play.circle.fill")
                                    .font(.system(size: 64))
                            }.accessibilityLabel(tr(player.playing ? "pause" : "play"))
                            Spacer()
                            control("forward.end.fill","next") { player.step(1) }
                            Spacer()
                            control(player.repeatMode == 1 ? "repeat.1" : "repeat","repeat") {
                                player.repeatMode = (player.repeatMode+1)%3
                            }.foregroundStyle(player.repeatMode == 0 ? .white : green)
                        }
                    }.padding(20)
                }.buttonStyle(.plain)
            }
        }.background(LinearGradient(colors: [Color(white: 0.2),charcoal],startPoint:.top,endPoint:.bottom))
            .sheet(isPresented: $showQueue) {
                NavigationStack {
                    List(player.queue.indices,id: \.self) { i in
                        Button(player.queue[i].title) { player.play(player.queue,i); showQueue = false }
                    }.navigationTitle(tr("queue"))
                }
            }
    }
    private func control(_ symbol: String, _ key: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) { Image(systemName: symbol).font(.title2).frame(width: 44,height: 44) }
            .accessibilityLabel(tr(key))
    }
}
