import SwiftUI
import AVKit
import WebKit
import UIKit

private let catalogueURL = URL(string: "https://raw.githubusercontent.com/ultron3000/ultron/main/cloudtv-app-catalogue.json")!
private let channelsURL = URL(string: "https://raw.githubusercontent.com/ultron3000/ultron/main/channels2.json")!

struct CloudItem: Identifiable, Hashable {
    let id: String
    let title: String
    let image: String
    let description: String
    let category: String
    let playback: String
    let pageURL: String
    let kind: String
    let year: String
    let seasonNumber: Int
    let episodeNumber: Int
    let releaseDate: String
    let runtime: String
    let source: [String: Any]

    init(_ value: [String: Any], kind: String) {
        title = (value["title"] as? String) ?? (value["name"] as? String) ?? "Untitled"
        let rawImage = (value["image"] as? String) ?? (value["img"] as? String) ?? (value["poster"] as? String) ?? (value["posterUrl"] as? String) ?? (value["thumbnail"] as? String) ?? (value["logo"] as? String) ?? ""
        image = Self.normalizedImageURL(rawImage)
        description = (value["description"] as? String) ?? (value["desc"] as? String) ?? (value["overview"] as? String) ?? ""
        category = (value["category"] as? String) ?? (value["genre"] as? String) ?? (value["language"] as? String) ?? ""
        let rawURL = (value["url"] as? String) ?? (value["href"] as? String) ?? ""
        let directPlayback = (kind == "series" || kind == "collection") ? "" : Self.resolvePlayback(value)
        playback = directPlayback.isEmpty && kind == "collection-item" ? rawURL : directPlayback
        pageURL = (kind == "series" || kind == "collection") ? rawURL : ""
        year = value["year"].map { String(describing: $0) } ?? (value["releaseYear"].map { String(describing: $0) } ?? "")
        seasonNumber = (value["season"] as? Int) ?? 1
        episodeNumber = (value["episode"] as? Int) ?? 0
        releaseDate = (value["releaseDate"] as? String) ?? ""
        runtime = (value["runtime"] as? String) ?? ""
        source = value
        self.kind = kind
        id = "\(kind)-\(title.lowercased())-\(playback)-\(pageURL)-\(seasonNumber)-\(episodeNumber)"
    }

    private static func normalizedImageURL(_ raw: String) -> String {
        let value = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !value.isEmpty else { return "" }
        if value.hasPrefix("//") { return "https:" + value }
        if let url = URL(string: value), let scheme = url.scheme?.lowercased(), ["http", "https"].contains(scheme) {
            return value
        }
        if value.hasPrefix("/") { return "https://cloudtv.store" + value }
        return ""
    }

    private static func resolvePlayback(_ value: [String: Any]) -> String {
        let preferred = ["high", "mpd", "manifest", "medium", "low", "m3u8", "hls", "url", "src", "file", "stream", "playback", "embed", "iframe", "link", "streamUrl", "playbackUrl", "video"]
        func find(_ candidate: Any?, depth: Int = 0) -> String {
            guard depth < 7 else { return "" }
            if let string = candidate as? String {
                let trimmed = string.trimmingCharacters(in: .whitespacesAndNewlines)
                if let url = URL(string: trimmed), ["http", "https"].contains(url.scheme?.lowercased() ?? "") { return trimmed }
                return ""
            }
            if let object = candidate as? [String: Any] {
                for key in preferred {
                    let found = find(object[key], depth: depth + 1)
                    if !found.isEmpty { return found }
                }
                for nested in object.values {
                    let found = find(nested, depth: depth + 1)
                    if !found.isEmpty { return found }
                }
            }
            if let array = candidate as? [Any] {
                for nested in array {
                    let found = find(nested, depth: depth + 1)
                    if !found.isEmpty { return found }
                }
            }
            return ""
        }
        let containers = ["video", "stream", "playback", "source", "streamUrl", "playbackUrl", "stream_url", "playback_url", "src", "url", "href", "link", "embed", "iframe", "file", "fileUrl", "mpd"]
        for key in containers {
            let found = find(value[key])
            if !found.isEmpty { return found }
        }
        return ""
    }

    static func == (lhs: CloudItem, rhs: CloudItem) -> Bool { lhs.id == rhs.id }
    func hash(into hasher: inout Hasher) { hasher.combine(id) }
}

@MainActor
final class CatalogueStore: ObservableObject {
    @Published var movies: [CloudItem] = []
    @Published var series: [CloudItem] = []
    @Published var animation: [CloudItem] = []
    @Published var channels: [CloudItem] = []
    @Published var curated: [CloudItem] = []
    @Published var sequels: [CloudItem] = []
    @Published var studios: [CloudItem] = []
    @Published var collectionDetails: [String: [CloudItem]] = [:]
    @Published var seriesDetails: [String: [CloudItem]] = [:]
    @Published var isLoading = true
    @Published var errorMessage: String?

    func refresh() async {
        isLoading = true
        errorMessage = nil
        do {
            async let catalogueRequest = URLSession.shared.data(from: catalogueURL)
            async let channelsRequest = URLSession.shared.data(from: channelsURL)
            let (catalogueResponse, channelsResponse) = try await (catalogueRequest, channelsRequest)
            UserDefaults.standard.set(catalogueResponse.0, forKey: "cloudtv.catalogue.cache")
            UserDefaults.standard.set(channelsResponse.0, forKey: "cloudtv.channels.cache")
            try apply(catalogueData: catalogueResponse.0, channelData: channelsResponse.0)
        } catch {
            if let savedCatalogue = UserDefaults.standard.data(forKey: "cloudtv.catalogue.cache"),
               let savedChannels = UserDefaults.standard.data(forKey: "cloudtv.channels.cache") {
                do {
                    try apply(catalogueData: savedCatalogue, channelData: savedChannels)
                    errorMessage = "Offline mode — showing your last saved Cloud TV library."
                } catch {
                    errorMessage = "Couldn't load Cloud TV. Check your connection and try again."
                }
            } else {
                errorMessage = "Couldn't load Cloud TV. Check your connection and try again."
            }
        }
        isLoading = false
    }

    private func apply(catalogueData: Data, channelData: Data) throws {
        let root = try JSONSerialization.jsonObject(with: catalogueData) as? [String: Any] ?? [:]
        movies = Self.items(root["movies"], kind: "movie")
        series = Self.items(root["series"], kind: "series")
        animation = movies.filter { $0.category.localizedCaseInsensitiveContains("animation") }
        curated = Self.items(root["curatedWorlds"], kind: "collection")
        sequels = Self.items(root["sequels"], kind: "collection")
        studios = Self.items(root["studioFranchises"], kind: "collection")
        let channelRoot = try JSONSerialization.jsonObject(with: channelData)
        channels = Self.items(channelRoot, kind: "live")
        var details: [String: [CloudItem]] = [:]
        if let rawDetails = root["collectionDetails"] as? [String: Any] {
            for (key, value) in rawDetails {
                if let detail = value as? [String: Any] {
                    details[key] = Self.items(detail["items"], kind: "collection-item")
                }
            }
        }
        collectionDetails = details
        var episodes: [String: [CloudItem]] = [:]
        if let rawSeriesDetails = root["seriesDetails"] as? [String: Any] {
            for (key, value) in rawSeriesDetails {
                if let detail = value as? [String: Any] {
                    episodes[key] = Self.items(detail["items"], kind: "episode")
                }
            }
        }
        seriesDetails = episodes
        if movies.isEmpty && series.isEmpty { throw URLError(.cannotParseResponse) }
    }

    func episodes(for series: CloudItem) -> [CloudItem] {
        guard let url = URL(string: series.pageURL),
              let last = url.pathComponents.last, last != "/" else { return [] }
        let key = last.replacingOccurrences(of: ".html", with: "")
        return (seriesDetails[key] ?? []).sorted {
            if $0.seasonNumber != $1.seasonNumber { return $0.seasonNumber < $1.seasonNumber }
            return $0.episodeNumber < $1.episodeNumber
        }
    }

    func items(for collection: CloudItem) -> [CloudItem] {
        let key: String
        if let url = URL(string: collection.pageURL), let last = url.pathComponents.last, last != "/" {
            key = last.replacingOccurrences(of: ".html", with: "")
        } else {
            key = collection.id
        }
        return collectionDetails[key] ?? []
    }

    private static func items(_ value: Any?, kind: String) -> [CloudItem] {
        guard let rows = value as? [[String: Any]] else { return [] }
        var seen = Set<String>()
        return rows.map { CloudItem($0, kind: kind) }.filter {
            !$0.title.isEmpty && seen.insert($0.id).inserted
        }
    }
}

@main
struct CloudTVApp: App {
    init() {
        URLCache.shared = URLCache(memoryCapacity: 96 * 1024 * 1024, diskCapacity: 512 * 1024 * 1024, diskPath: "cloudtv-image-cache")
    }

    @StateObject private var store = CatalogueStore()
    var body: some Scene {
        WindowGroup {
            CloudHomeView()
                .environmentObject(store)
                .preferredColorScheme(.dark)
                .task { await store.refresh() }
        }
    }
}

struct CloudHomeView: View {
    @EnvironmentObject private var store: CatalogueStore
    @State private var selectedTab = "For You"
    @State private var searchText = ""
    @State private var selectedItem: CloudItem?
    @State private var selectedLiveChannel: CloudItem?
    @State private var selectedCategory = "All"
    @State private var showDiscovery = false
    @State private var showAppMenu = false
    @State private var heroIndex = 0
    private let tabs = ["For You", "Movies", "Series", "Animation", "Live TV", "Collections"]

    private var currentItems: [CloudItem] {
        switch selectedTab {
        case "Movies": return store.movies.filter { !$0.category.localizedCaseInsensitiveContains("animation") }
        case "Series": return store.series
        case "Animation": return store.animation
        case "Live TV": return store.channels
        case "Collections": return store.curated + store.sequels + store.studios
        case "For You": return store.movies + store.series + store.channels + store.curated + store.sequels + store.studios
        default: return store.movies + store.series + store.animation
        }
    }
    private var filtered: [CloudItem] {
        let categoryItems = selectedTab == "Movies" && selectedCategory != "All"
            ? currentItems.filter { $0.category.localizedCaseInsensitiveCompare(selectedCategory) == .orderedSame }
            : currentItems
        guard !searchText.isEmpty else { return categoryItems }
        return categoryItems.filter { $0.title.localizedCaseInsensitiveContains(searchText) || $0.category.localizedCaseInsensitiveContains(searchText) }
    }

    var body: some View {
        ZStack {
            Color(red: 0.025, green: 0.035, blue: 0.065).ignoresSafeArea()
            VStack(spacing: 0) {
                header
                searchBar
                catalogueContent
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                bottomNavigation
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        .task {
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 20_000_000_000)
                if !Task.isCancelled && selectedTab == "For You" { heroIndex += 1 }
            }
        }
        .sheet(item: $selectedItem) { item in
            ItemDetailView(item: item)
        }
        .fullScreenCover(item: $selectedLiveChannel) { item in
            CloudPlayerView(item: item, channels: store.channels)
        }
        .sheet(isPresented: $showAppMenu) {
            AppMenuView(onSelect: { tab in
                selectedTab = tab
                selectedCategory = "All"
                searchText = ""
                showAppMenu = false
            }, onDiscover: {
                showAppMenu = false
                showDiscovery = true
            })
            .environmentObject(store)
            .presentationDetents([.medium, .large])
            .presentationDragIndicator(.visible)
        }
        .sheet(isPresented: $showDiscovery) {
            DiscoveryGameView(items: store.movies + store.series) { item in
                selectedItem = item
                showDiscovery = false
            }
        }
    }

    private var searchBar: some View {
        HStack(spacing: 10) {
            Image(systemName: "magnifyingglass").foregroundStyle(.cyan)
            TextField("Search movies, series, studios…", text: $searchText)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
            if !searchText.isEmpty {
                Button { searchText = "" } label: {
                    Image(systemName: "xmark.circle.fill").foregroundStyle(.white.opacity(0.5))
                }
            }
        }
        .padding(.horizontal, 13).padding(.vertical, 11)
        .background(Color.white.opacity(0.07), in: RoundedRectangle(cornerRadius: 13))
        .padding(.horizontal, 14).padding(.bottom, 8)
    }

    private var bottomNavigation: some View {
        HStack(spacing: 0) {
            ForEach(tabs, id: \.self) { tab in
                Button {
                    selectedTab = tab
                    selectedCategory = "All"
                    searchText = ""
                } label: {
                    VStack(spacing: 4) {
                        Image(systemName: tabIcon(tab)).font(.system(size: 16, weight: .semibold))
                        Text(tab == "For You" ? "HOME" : tab.uppercased())
                            .font(.system(size: 8, weight: .bold)).lineLimit(1).minimumScaleFactor(0.75)
                    }
                    .foregroundStyle(selectedTab == tab ? Color.cyan : Color.white.opacity(0.48))
                    .frame(maxWidth: .infinity).padding(.top, 9).padding(.bottom, 7)
                    .background(selectedTab == tab ? Color.cyan.opacity(0.09) : Color.clear)
                }
                .buttonStyle(.plain)
            }
        }
        .background(Color(red: 0.035, green: 0.05, blue: 0.085))
        .overlay(alignment: .top) { Rectangle().fill(Color.white.opacity(0.08)).frame(height: 1) }
    }

    private func tabIcon(_ tab: String) -> String {
        switch tab {
        case "Movies": return "film"
        case "Series": return "tv"
        case "Animation": return "sparkles.tv"
        case "Live TV": return "dot.radiowaves.left.and.right"
        case "Collections": return "square.grid.2x2"
        default: return "house.fill"
        }
    }

    @ViewBuilder
    private var catalogueContent: some View {
        if store.isLoading {
            loadingView
        } else if store.errorMessage != nil && currentItems.isEmpty {
            errorView
        } else if selectedTab == "For You" && searchText.isEmpty {
            homeShelves
        } else {
            resultsGrid
        }
    }

    private var loadingView: some View {
        VStack {
            Spacer()
            ProgressView("Loading Cloud TV…").tint(.cyan)
            Spacer()
        }
    }

    private var errorView: some View {
        VStack(spacing: 14) {
            Spacer()
            Image(systemName: "wifi.slash").font(.system(size: 34)).foregroundStyle(.cyan)
            Text(store.errorMessage ?? "Unable to load catalogue")
                .font(.system(size: 16, weight: .semibold)).multilineTextAlignment(.center)
            Text("Your saved app remains available. Retry when you're online.")
                .font(.system(size: 12)).foregroundStyle(.white.opacity(0.6)).multilineTextAlignment(.center)
            Button("Try again") {
                Task { await store.refresh() }
            }
            .buttonStyle(.borderedProminent)
            .tint(.cyan)
            Spacer()
        }
    }

    private var homeShelves: some View {
        ScrollView {
            VStack(spacing: 22) {
                featured
                shelf("Popular Movies", items: Array(store.movies.prefix(18)))
                shelf("Series to Explore", items: Array(store.series.prefix(18)))
                shelf("Animation", items: Array(store.animation.prefix(18)))
                shelf("Live TV", items: Array(store.channels.prefix(18)))
                shelf("Curated Worlds", items: Array(store.curated.prefix(18)))
                shelf("Sequels", items: Array(store.sequels.prefix(18)))
                shelf("Studios & Franchises", items: Array(store.studios.prefix(18)))
            }
            .padding(.bottom, 24)
        }
        .refreshable { await store.refresh() }
    }

    private var resultsGrid: some View {
        ScrollView {
            VStack(spacing: 12) {
                if selectedTab == "Movies" {
                    let categories = ["All", "English", "Hindi", "Marathi"].filter { category in
                        category == "All" || store.movies.contains { $0.category.localizedCaseInsensitiveCompare(category) == .orderedSame }
                    }
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(categories, id: \.self) { category in
                                Button(category) { selectedCategory = category }
                                    .font(.system(size: 11, weight: .semibold))
                                    .padding(.horizontal, 13).padding(.vertical, 8)
                                    .background(selectedCategory == category ? Color.cyan.opacity(0.22) : Color.white.opacity(0.07), in: Capsule())
                                    .foregroundStyle(selectedCategory == category ? Color.cyan : Color.white.opacity(0.7))
                            }
                        }.padding(.horizontal, 14)
                    }
                }
                if selectedTab == "Live TV" {
                    LazyVGrid(columns: [GridItem(.flexible(), spacing: 12), GridItem(.flexible(), spacing: 12)], spacing: 14) {
                        ForEach(filtered) { item in
                            ChannelCard(item: item) { selectedLiveChannel = item }
                        }
                    }
                    .padding(.horizontal, 14).padding(.top, 4)
                } else {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 106, maximum: 170), spacing: 12)], spacing: 16) {
                        ForEach(filtered) { item in
                            PosterCard(item: item) { selectedItem = item }
                        }
                    }
                    .padding(.horizontal, 14).padding(.top, 4)
                }
            }
        }
        .refreshable { await store.refresh() }
    }

    private var header: some View {
        HStack(spacing: 10) {
            Button { showAppMenu = true } label: {
                Image(systemName: "line.3.horizontal").font(.system(size: 18, weight: .semibold))
                    .foregroundStyle(.cyan).frame(width: 34, height: 36)
            }
            AsyncImage(url: URL(string: "https://static.readdy.ai/image/0ece273271e400e488b9947cb1e99e9a/a79b6f32c71c4ee2094ead0eb9c84c9b.png")) { phase in
                if let image = phase.image { image.resizable().scaledToFill() }
                else { RoundedRectangle(cornerRadius: 11).fill(LinearGradient(colors: [.cyan, .purple], startPoint: .topLeading, endPoint: .bottomTrailing)).overlay(Image(systemName: "play.fill").foregroundStyle(.black)) }
            }
            .frame(width: 38, height: 38).clipShape(Circle())
            VStack(alignment: .leading, spacing: 1) {
                Text("CLOUD TV").font(.system(size: 17, weight: .black, design: .rounded)).tracking(1.3)
                Text("YOUR ENTERTAINMENT UNIVERSE").font(.system(size: 8, weight: .bold)).tracking(0.7).foregroundStyle(.cyan).lineLimit(1).minimumScaleFactor(0.65).fixedSize(horizontal: false, vertical: true)
            }
            Spacer()
            Button { heroIndex += 1 } label: {
                Image(systemName: "shuffle").font(.system(size: 15, weight: .semibold)).foregroundStyle(.cyan).padding(10).background(.white.opacity(0.08), in: Circle())
            }
            Button { Task { await store.refresh() } } label: {
                Image(systemName: "arrow.clockwise").font(.system(size: 15, weight: .semibold)).foregroundStyle(.white).padding(10).background(.white.opacity(0.08), in: Circle())
            }
        }.padding(.horizontal, 16).padding(.top, 8).padding(.bottom, 7)
    }

    private var featured: some View {
        let heroItems = (store.movies + store.series).filter { !$0.image.isEmpty }
        if heroItems.isEmpty {
            return AnyView(
                VStack(alignment: .leading, spacing: 9) {
                    Text("CLOUD TV DISCOVER").font(.system(size: 11, weight: .bold)).tracking(2).foregroundStyle(.cyan)
                    Text("Your entertainment universe").font(.system(size: 27, weight: .bold, design: .rounded))
                    Text("Movies, series, animation and live channels — all in one place.")
                        .font(.system(size: 13)).foregroundStyle(.white.opacity(0.62))
                }
                .padding(18).frame(maxWidth: .infinity, alignment: .leading)
                .background(Color.white.opacity(0.06), in: RoundedRectangle(cornerRadius: 20))
                .padding(.horizontal, 14).padding(.top, 8)
            )
        }
        let hero = heroItems[heroIndex % heroItems.count]
        return AnyView(
            ZStack {
                AsyncImage(url: URL(string: hero.image)) { phase in
                    if let image = phase.image {
                        image.resizable().scaledToFill().blur(radius: 22).opacity(0.32)
                    } else {
                        LinearGradient(colors: [.cyan.opacity(0.22), .purple.opacity(0.18), Color.black], startPoint: .topLeading, endPoint: .bottomTrailing)
                    }
                }
                .frame(maxWidth: .infinity).frame(height: 224).clipped()
                LinearGradient(colors: [Color(red: 0.025, green: 0.035, blue: 0.065).opacity(0.25), Color(red: 0.025, green: 0.035, blue: 0.065).opacity(0.96)], startPoint: .top, endPoint: .bottom)
                HStack(spacing: 14) {
                    AsyncImage(url: URL(string: hero.image)) { phase in
                        if let image = phase.image { image.resizable().scaledToFit() }
                        else { RoundedRectangle(cornerRadius: 12).fill(Color.white.opacity(0.08)) }
                    }
                    .frame(width: 112, height: 166)
                    .clipShape(RoundedRectangle(cornerRadius: 12))
                    .overlay(RoundedRectangle(cornerRadius: 12).stroke(Color.white.opacity(0.18), lineWidth: 1))
                    .shadow(color: .black.opacity(0.4), radius: 12, y: 5)
                    VStack(alignment: .leading, spacing: 7) {
                        Text(hero.category.uppercased().isEmpty ? "FEATURED" : hero.category.uppercased())
                            .font(.system(size: 9, weight: .black)).tracking(1.4).foregroundStyle(.cyan).lineLimit(1)
                        Text(hero.title)
                            .font(.system(size: 19, weight: .black, design: .rounded))
                            .lineLimit(3).minimumScaleFactor(0.8)
                        if !hero.year.isEmpty {
                            Text(hero.year).font(.system(size: 10, weight: .semibold)).foregroundStyle(.white.opacity(0.65))
                        }
                        if !hero.description.isEmpty {
                            Text(hero.description).font(.system(size: 10)).foregroundStyle(.white.opacity(0.72)).lineLimit(3)
                        }
                        Spacer(minLength: 0)
                        HStack(spacing: 7) {
                            Button { selectedItem = hero } label: {
                                Label("Explore", systemImage: "play.fill").font(.system(size: 10, weight: .bold))
                                    .padding(.horizontal, 11).padding(.vertical, 8)
                                    .background(Color.cyan, in: Capsule()).foregroundStyle(.black)
                            }
                            Button { heroIndex = (heroIndex + 1) % heroItems.count } label: {
                                Image(systemName: "shuffle").font(.system(size: 11, weight: .bold))
                                    .padding(8).background(Color.white.opacity(0.13), in: Circle()).foregroundStyle(.white)
                            }
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .frame(height: 166)
                }
                .padding(14)
            }
            .frame(height: 224)
            .clipShape(RoundedRectangle(cornerRadius: 18))
            .overlay(RoundedRectangle(cornerRadius: 18).stroke(Color.white.opacity(0.1), lineWidth: 1))
            .padding(.horizontal, 14).padding(.top, 8)
        )
    }

    private func shelf(_ title: String, items: [CloudItem]) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack { Text(title).font(.system(size: 17, weight: .bold)); Spacer(); Text("EXPLORE").font(.system(size: 9, weight: .bold)).tracking(1).foregroundStyle(.cyan) }
                .padding(.horizontal, 15)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(alignment: .top, spacing: 11) {
                    ForEach(items) { item in
                        if title == "Live TV" {
                            ChannelCard(item: item, compact: true) { selectedLiveChannel = item }
                        } else {
                            PosterCard(item: item, compact: true) { selectedItem = item }
                        }
                    }
                }.padding(.horizontal, 15)
            }
        }.padding(.top, 22)
    }
}

private struct CloudMenuDestination: Identifiable {
    let title: String
    let icon: String
    var id: String { title }
}

struct AppMenuView: View {
    @EnvironmentObject private var store: CatalogueStore
    @Environment(\.dismiss) private var dismiss
    let onSelect: (String) -> Void
    let onDiscover: () -> Void
    private let sections = [
        CloudMenuDestination(title: "For You", icon: "house.fill"),
        CloudMenuDestination(title: "Movies", icon: "film"),
        CloudMenuDestination(title: "Series", icon: "tv"),
        CloudMenuDestination(title: "Animation", icon: "sparkles.tv"),
        CloudMenuDestination(title: "Live TV", icon: "dot.radiowaves.left.and.right"),
        CloudMenuDestination(title: "Collections", icon: "square.grid.2x2")
    ]

    var body: some View {
        NavigationStack {
            ZStack {
                Color(red: 0.025, green: 0.035, blue: 0.065).ignoresSafeArea()
                ScrollView {
                    VStack(alignment: .leading, spacing: 10) {
                        HStack(spacing: 12) {
                            Image(systemName: "play.rectangle.fill")
                                .font(.system(size: 25, weight: .bold)).foregroundStyle(.cyan)
                            VStack(alignment: .leading, spacing: 3) {
                                Text("CLOUD TV").font(.system(size: 19, weight: .black, design: .rounded)).tracking(1.2)
                                Text("YOUR ENTERTAINMENT UNIVERSE")
                                    .font(.system(size: 9, weight: .bold)).tracking(1).foregroundStyle(.cyan)
                            }
                        }
                        .padding(.bottom, 10)
                        Text("BROWSE").font(.system(size: 10, weight: .bold)).tracking(1.5).foregroundStyle(.white.opacity(0.45))
                        ForEach(sections) { section in
                            Button { onSelect(section.title); dismiss() } label: {
                                HStack(spacing: 13) {
                                    Image(systemName: section.icon).frame(width: 23).foregroundStyle(.cyan)
                                    Text(section.title).font(.system(size: 15, weight: .semibold))
                                    Spacer()
                                    Image(systemName: "chevron.right").font(.system(size: 10, weight: .bold)).foregroundStyle(.white.opacity(0.35))
                                }
                                .foregroundStyle(.white).padding(.horizontal, 13).padding(.vertical, 12)
                                .background(Color.white.opacity(0.055), in: RoundedRectangle(cornerRadius: 12))
                            }.buttonStyle(.plain)
                        }
                        Divider().overlay(Color.white.opacity(0.12)).padding(.vertical, 5)
                        Button { onDiscover(); dismiss() } label: {
                            Label("Discover something new", systemImage: "sparkles")
                                .font(.system(size: 14, weight: .bold)).foregroundStyle(.black)
                                .frame(maxWidth: .infinity).padding(13)
                                .background(LinearGradient(colors: [.cyan, .purple], startPoint: .leading, endPoint: .trailing), in: RoundedRectangle(cornerRadius: 12))
                        }.buttonStyle(.plain)
                        Button { Task { await store.refresh() }; dismiss() } label: {
                            Label("Refresh Cloud TV library", systemImage: "arrow.clockwise")
                                .font(.system(size: 13, weight: .semibold)).foregroundStyle(.white)
                                .frame(maxWidth: .infinity).padding(12)
                                .background(Color.white.opacity(0.07), in: RoundedRectangle(cornerRadius: 12))
                        }.buttonStyle(.plain)
                        Link(destination: URL(string: "https://cloudtv.store")!) {
                            Label("Visit Cloud TV website", systemImage: "safari")
                                .font(.system(size: 13, weight: .semibold)).foregroundStyle(.cyan)
                                .frame(maxWidth: .infinity).padding(12)
                        }
                    }.padding(18)
                }
            }
            .navigationTitle("Menu")
            .navigationBarTitleDisplayMode(.inline)
            .navigationBarItems(trailing: Button("Close") { dismiss() })
        }
        .preferredColorScheme(.dark)
    }
}

struct DiscoveryGameView: View {
    let items: [CloudItem]
    let onOpen: (CloudItem) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var selection: CloudItem?

    var body: some View {
        NavigationStack {
            ZStack {
                Color(red: 0.025, green: 0.035, blue: 0.065).ignoresSafeArea()
                VStack(spacing: 18) {
                    Text("THE CLOUD TV DISCOVERY GAME")
                        .font(.system(size: 10, weight: .bold)).tracking(2).foregroundStyle(.cyan)
                    Text("Let the universe\\npick your next watch.")
                        .font(.system(size: 27, weight: .black, design: .rounded))
                        .multilineTextAlignment(.center)
                    if let item = selection {
                        AsyncImage(url: URL(string: item.image)) { phase in
                            if let image = phase.image { image.resizable().scaledToFill() }
                            else { Color.white.opacity(0.06) }
                        }
                        .frame(width: 190, height: 260).clipShape(RoundedRectangle(cornerRadius: 18))
                        Text(item.title).font(.system(size: 19, weight: .bold)).multilineTextAlignment(.center)
                        Text(item.category.uppercased()).font(.system(size: 10, weight: .bold)).foregroundStyle(.cyan)
                        Button { onOpen(item); dismiss() } label: {
                            Label("Explore this pick", systemImage: "arrow.right")
                                .font(.system(size: 13, weight: .bold)).frame(maxWidth: .infinity).padding(14)
                                .background(Color.cyan, in: RoundedRectangle(cornerRadius: 13)).foregroundStyle(.black)
                        }
                    } else {
                        Image(systemName: "sparkles").font(.system(size: 58)).foregroundStyle(.cyan)
                        Text("Your next discovery is waiting.")
                            .font(.system(size: 13)).foregroundStyle(.white.opacity(0.65))
                    }
                    Button {
                        selection = items.randomElement()
                    } label: {
                        Label("Surprise me", systemImage: "shuffle")
                            .font(.system(size: 13, weight: .bold)).frame(maxWidth: .infinity).padding(14)
                            .background(Color.white.opacity(0.1), in: RoundedRectangle(cornerRadius: 13)).foregroundStyle(.white)
                    }
                    .disabled(items.isEmpty)
                }
                .padding(22)
            }
            .navigationBarItems(trailing: Button("Close") { dismiss() })
        }
        .preferredColorScheme(.dark)
        .onAppear { if selection == nil { selection = items.randomElement() } }
    }
}

struct PosterCard: View {
    let item: CloudItem
    var compact = false
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            VStack(alignment: .leading, spacing: 6) {
                AsyncImage(url: URL(string: item.image)) { phase in
                    if let image = phase.image { image.resizable().scaledToFill() }
                    else { ZStack { Color.white.opacity(0.07); Image(systemName: "film").foregroundStyle(.white.opacity(0.25)) } }
                }
                .frame(width: compact ? 112 : nil, height: compact ? 158 : 150)
                .frame(maxWidth: compact ? nil : .infinity)
                .clipShape(RoundedRectangle(cornerRadius: 10))
                Text(item.title).font(.system(size: 11, weight: .semibold)).lineLimit(2).multilineTextAlignment(.leading).foregroundStyle(.white)
                if !item.category.isEmpty { Text(item.category.uppercased()).font(.system(size: 8, weight: .bold)).foregroundStyle(.cyan).lineLimit(1) }
            }.frame(width: compact ? 112 : nil, alignment: .leading)
        }.buttonStyle(.plain)
    }
}

struct ChannelCard: View {
    let item: CloudItem
    var compact = false
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            VStack(alignment: .leading, spacing: 7) {
                ZStack {
                    RoundedRectangle(cornerRadius: 12).fill(Color.white.opacity(0.075))
                    AsyncImage(url: URL(string: item.image)) { phase in
                        if let image = phase.image {
                            image.resizable().scaledToFit().padding(9)
                        } else {
                            Image(systemName: "tv").font(.system(size: 25, weight: .medium)).foregroundStyle(.white.opacity(0.35))
                        }
                    }
                }
                .frame(maxWidth: .infinity)
                .aspectRatio(16 / 9, contentMode: .fit)
                Text(item.title)
                    .font(.system(size: 12, weight: .semibold))
                    .lineLimit(2).multilineTextAlignment(.leading)
                    .foregroundStyle(.white)
                HStack(spacing: 5) {
                    Circle().fill(Color.red).frame(width: 6, height: 6)
                    Text("LIVE").font(.system(size: 8, weight: .black)).foregroundStyle(.red)
                    Spacer(minLength: 4)
                    Text((item.source["language"] as? String) ?? item.category)
                        .font(.system(size: 8, weight: .bold))
                        .foregroundStyle(.cyan).lineLimit(1)
                }
            }
            .frame(width: compact ? 150 : nil, alignment: .leading)
        }
        .buttonStyle(.plain)
    }
}

struct ItemDetailView: View {
    let item: CloudItem
    @Environment(\.dismiss) private var dismiss
    @EnvironmentObject private var store: CatalogueStore
    @State private var showPlayer = false
    @State private var showSeriesPage = false
    @State private var selectedCollectionItem: CloudItem?
    @State private var selectedEpisode: CloudItem?
    @State private var selectedSeason = 1

    private var seriesEpisodes: [CloudItem] { store.episodes(for: item) }
    private var availableSeasons: [Int] { Array(Set(seriesEpisodes.map(\.seasonNumber))).sorted() }
    private var seasonEpisodes: [CloudItem] { seriesEpisodes.filter { $0.seasonNumber == selectedSeason } }

    private var collectionItems: [CloudItem] {
        store.items(for: item)
    }

    var body: some View {
        NavigationStack {
            ZStack {
                Color(red: 0.025, green: 0.035, blue: 0.065).ignoresSafeArea()
                ScrollView {
                    VStack(alignment: .leading, spacing: 16) {
                        if !item.image.isEmpty {
                            AsyncImage(url: URL(string: item.image)) { $0.resizable().scaledToFit() }
                                placeholder: { Color.white.opacity(0.08).frame(height: 280) }
                                .frame(maxWidth: .infinity).frame(maxHeight: 340).clipShape(RoundedRectangle(cornerRadius: 16))
                        }
                        Text(item.title).font(.system(size: 25, weight: .bold, design: .rounded))
                        HStack(spacing: 8) {
                            if !item.year.isEmpty { Text(item.year) }
                            if !item.category.isEmpty { Text(item.category) }
                            Text(item.kind.uppercased())
                        }.font(.system(size: 11, weight: .semibold)).foregroundStyle(.cyan)
                        if !item.description.isEmpty { Text(item.description).font(.system(size: 14)).foregroundStyle(.white.opacity(0.75)) }

                        if item.kind == "collection" {
                            if collectionItems.isEmpty {
                                Text("This collection is available on Cloud TV. Open its collection page to view the latest contents.")
                                    .font(.system(size: 13)).foregroundStyle(.white.opacity(0.65))
                                if let url = URL(string: item.pageURL) {
                                    Link("Open collection page", destination: url).foregroundStyle(.cyan)
                                }
                            } else {
                                Text("IN THIS COLLECTION").font(.system(size: 11, weight: .bold)).tracking(1.4).foregroundStyle(.cyan)
                                LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible()), GridItem(.flexible())], spacing: 14) {
                                    ForEach(collectionItems) { entry in
                                        PosterCard(item: entry) { selectedCollectionItem = entry }
                                    }
                                }
                            }
                        } else if item.kind == "series" {
                            if seriesEpisodes.isEmpty {
                                Text("Episode information is not available right now.")
                                    .font(.system(size: 13)).foregroundStyle(.white.opacity(0.65))
                                if !item.pageURL.isEmpty {
                                    Link("Open series page", destination: URL(string: item.pageURL)!).foregroundStyle(.cyan)
                                }
                            } else {
                                HStack {
                                    Text("SEASONS & EPISODES").font(.system(size: 11, weight: .bold)).tracking(1.4).foregroundStyle(.cyan)
                                    Spacer()
                                    Menu {
                                        ForEach(availableSeasons, id: \.self) { season in
                                            Button("Season \(season)") { selectedSeason = season }
                                        }
                                    } label: {
                                        Label("Season \(selectedSeason)", systemImage: "chevron.down")
                                            .font(.system(size: 12, weight: .semibold)).foregroundStyle(.cyan)
                                            .padding(.horizontal, 12).padding(.vertical, 8)
                                            .background(Color.white.opacity(0.08), in: Capsule())
                                    }
                                }
                                if let firstPlayable = seasonEpisodes.first(where: { !$0.playback.isEmpty && $0.playback != "00" }) {
                                    Button { selectedEpisode = firstPlayable } label: {
                                        Label("Play Season \(selectedSeason)", systemImage: "play.fill")
                                            .font(.system(size: 13, weight: .bold)).frame(maxWidth: .infinity).padding(12)
                                            .background(LinearGradient(colors: [.cyan, .purple], startPoint: .leading, endPoint: .trailing), in: RoundedRectangle(cornerRadius: 12)).foregroundStyle(.black)
                                    }
                                }
                                Text("\(seasonEpisodes.count) EPISODES").font(.system(size: 9, weight: .bold)).foregroundStyle(.white.opacity(0.45))
                                ForEach(seasonEpisodes) { episode in
                                    Button {
                                        if !episode.playback.isEmpty && episode.playback != "00" {
                                            selectedEpisode = episode
                                        }
                                    } label: {
                                        HStack(spacing: 12) {
                                            AsyncImage(url: URL(string: episode.image)) { phase in
                                                if let image = phase.image { image.resizable().scaledToFill() }
                                                else { Color.white.opacity(0.08) }
                                            }
                                            .frame(width: 88, height: 58).clipShape(RoundedRectangle(cornerRadius: 8))
                                            VStack(alignment: .leading, spacing: 4) {
                                                Text(episode.episodeNumber > 0 ? "Episode \(episode.episodeNumber) · \(episode.title)" : episode.title)
                                                    .font(.system(size: 13, weight: .semibold)).foregroundStyle(.white)
                                                if !episode.releaseDate.isEmpty {
                                                    Text(episode.releaseDate).font(.system(size: 10)).foregroundStyle(.cyan)
                                                }
                                                if !episode.description.isEmpty {
                                                    Text(episode.description).font(.system(size: 10)).foregroundStyle(.white.opacity(0.6)).lineLimit(2)
                                                }
                                                if episode.playback.isEmpty || episode.playback == "00" {
                                                    Text("COMING SOON").font(.system(size: 9, weight: .bold)).foregroundStyle(.orange)
                                                }
                                            }
                                            Spacer(minLength: 0)
                                            if !episode.playback.isEmpty && episode.playback != "00" {
                                                Image(systemName: "play.circle.fill").font(.system(size: 22)).foregroundStyle(.cyan)
                                            }
                                        }
                                        .padding(9)
                                        .background(Color.white.opacity(0.055), in: RoundedRectangle(cornerRadius: 12))
                                    }
                                    .buttonStyle(.plain)
                                    .disabled(episode.playback.isEmpty || episode.playback == "00")
                                }
                            }
                        } else if !item.playback.isEmpty {
                            Button { showPlayer = true } label: {
                                Label(item.kind == "live" ? "Watch Live" : "Play", systemImage: "play.fill")
                                    .font(.system(size: 15, weight: .bold)).frame(maxWidth: .infinity).padding(15)
                                    .background(LinearGradient(colors: [.cyan, .purple], startPoint: .leading, endPoint: .trailing), in: RoundedRectangle(cornerRadius: 13)).foregroundStyle(.black)
                            }
                        } else if item.kind == "series", !item.pageURL.isEmpty {
                            Button { showSeriesPage = true } label: {
                                Label("Open Series & Episodes", systemImage: "play.rectangle")
                                    .font(.system(size: 15, weight: .bold)).frame(maxWidth: .infinity).padding(15)
                                    .background(LinearGradient(colors: [.cyan, .purple], startPoint: .leading, endPoint: .trailing), in: RoundedRectangle(cornerRadius: 13)).foregroundStyle(.black)
                            }
                        }
                    }.padding(16)
                }
            }
            .navigationBarItems(trailing: Button("Close") { dismiss() })
            .fullScreenCover(isPresented: $showPlayer) { CloudPlayerView(item: item, channels: store.channels) }
            .fullScreenCover(isPresented: $showSeriesPage) {
                if let url = URL(string: item.pageURL) { SeriesPageView(url: url, title: item.title) }
            }
            .sheet(item: $selectedCollectionItem) { entry in ItemDetailView(item: entry) }
            .fullScreenCover(item: $selectedEpisode) { episode in
                CloudPlayerView(item: episode, channels: store.channels)
            }
        }
        .preferredColorScheme(.dark)
        .onAppear {
            if let first = availableSeasons.first { selectedSeason = first }
        }
    }
}

struct SeriesPageView: View {
    let url: URL
    let title: String
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        NavigationStack {
            ProviderWebView(url: url).background(.black)
                .navigationTitle(title).navigationBarTitleDisplayMode(.inline)
                .navigationBarItems(leading: Button("Done") { dismiss() })
        }.preferredColorScheme(.dark)
    }
}

struct CloudPlayerView: View {
    let item: CloudItem
    let channels: [CloudItem]
    @Environment(\.dismiss) private var dismiss

    private var isLive: Bool { item.kind == "live" }

    private var payload: String {
        func enriched(_ entry: CloudItem) -> [String: Any] {
            var value = entry.source
            value["title"] = entry.title
            value["_appResolvedUrl"] = entry.playback
            return value
        }
        let object: [String: Any]
        if isLive {
            let index = channels.firstIndex(where: { $0.id == item.id }) ?? 0
            object = ["mode": "live", "index": index, "list": channels.map(enriched)]
        } else {
            let media = enriched(item)
            object = ["mode": "movie", "item": media, "index": 0, "list": [media]]
        }
        guard let data = try? JSONSerialization.data(withJSONObject: object, options: [.fragmentsAllowed]),
              let string = String(data: data, encoding: .utf8) else { return "{}" }
        return string
    }

    private var directNativeStreamURL: URL? {
        guard isLive, let url = URL(string: item.playback) else { return nil }
        let value = item.playback.lowercased()
        if value.contains(".m3u8") || value.contains(".mp4") { return url }
        return nil
    }

    private var directCloudProviderURL: URL? {
        guard isLive, item.playback.lowercased().contains("cloudtv.store/cloud/") else { return nil }
        return URL(string: item.playback)
    }

    var body: some View {
        Group {
            if let providerURL = directCloudProviderURL {
                ZStack(alignment: .topTrailing) {
                    DirectCloudChannelView(url: providerURL)
                    Button { dismiss() } label: {
                        Image(systemName: "xmark.circle.fill")
                            .font(.system(size: 30)).symbolRenderingMode(.palette)
                            .foregroundStyle(.white, .black.opacity(0.7))
                            .padding(.top, 52).padding(.trailing, 16)
                    }
                }
            } else if let streamURL = directNativeStreamURL {
                NativeCloudStreamPlayer(url: streamURL) { dismiss() }
            } else {
                CloudPlayerWebView(payload: payload, isLive: isLive) {
                    dismiss()
                }
            }
        }
        .ignoresSafeArea()
        .background(.black)
        .preferredColorScheme(.dark)
    }
}

struct DirectCloudChannelView: UIViewRepresentable {
    let url: URL

    func makeCoordinator() -> Coordinator { Coordinator() }

    func makeUIView(context: Context) -> WKWebView {
        let content = WKUserContentController()
        let configuration = WKWebViewConfiguration()
        configuration.userContentController = content
        configuration.allowsInlineMediaPlayback = true
        configuration.allowsAirPlayForMediaPlayback = true
        configuration.allowsPictureInPictureMediaPlayback = true
        configuration.mediaTypesRequiringUserActionForPlayback = []
        let webView = WKWebView(frame: .zero, configuration: configuration)
        webView.backgroundColor = .black
        webView.isOpaque = false
        webView.scrollView.isScrollEnabled = true
        webView.navigationDelegate = context.coordinator
        webView.uiDelegate = context.coordinator
        installCloudTVAdBlockRules(on: webView) {
            webView.load(URLRequest(url: url, cachePolicy: .useProtocolCachePolicy, timeoutInterval: 30))
        }
        return webView
    }

    func updateUIView(_ uiView: WKWebView, context: Context) {}

    final class Coordinator: NSObject, WKNavigationDelegate, WKUIDelegate {
        func webView(_ webView: WKWebView, createWebViewWith configuration: WKWebViewConfiguration, for navigationAction: WKNavigationAction, windowFeatures: WKWindowFeatures) -> WKWebView? {
            if navigationAction.targetFrame == nil {
                webView.load(navigationAction.request)
            }
            return nil
        }

        func webView(_ webView: WKWebView, decidePolicyFor navigationAction: WKNavigationAction, decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
            guard let scheme = navigationAction.request.url?.scheme?.lowercased() else {
                decisionHandler(.cancel)
                return
            }
            if ["http", "https", "about", "blob", "data"].contains(scheme) {
                decisionHandler(.allow)
            } else {
                decisionHandler(.cancel)
            }
        }
    }
}

struct NativeCloudStreamPlayer: UIViewControllerRepresentable {
    let url: URL
    let onClose: () -> Void

    func makeUIViewController(context: Context) -> AVPlayerViewController {
        let controller = AVPlayerViewController()
        controller.showsPlaybackControls = true
        controller.allowsPictureInPicturePlayback = true
        controller.player = AVPlayer(url: url)
        controller.player?.automaticallyWaitsToMinimizeStalling = true
        controller.player?.play()
        let close = UIButton(type: .system)
        close.setImage(UIImage(systemName: "xmark.circle.fill"), for: .normal)
        close.tintColor = .white
        close.backgroundColor = UIColor.black.withAlphaComponent(0.55)
        close.layer.cornerRadius = 19
        close.translatesAutoresizingMaskIntoConstraints = false
        close.addAction(UIAction { _ in onClose() }, for: .touchUpInside)
        controller.contentOverlayView?.addSubview(close)
        NSLayoutConstraint.activate([
            close.topAnchor.constraint(equalTo: controller.contentOverlayView!.safeAreaLayoutGuide.topAnchor, constant: 12),
            close.trailingAnchor.constraint(equalTo: controller.contentOverlayView!.trailingAnchor, constant: -14),
            close.widthAnchor.constraint(equalToConstant: 38),
            close.heightAnchor.constraint(equalToConstant: 38)
        ])
        return controller
    }

    func updateUIViewController(_ controller: AVPlayerViewController, context: Context) {}
    static func dismantleUIViewController(_ controller: AVPlayerViewController, coordinator: ()) {
        controller.player?.pause()
        controller.player = nil
    }
}

private func installCloudTVAdBlockRules(on webView: WKWebView, then loadContent: @escaping () -> Void) {
    let rules = """
    [
      {
        "trigger": {
          "url-filter": "^https?://([^/]+\\.)*(bendspecimen\\.com|bancadeltempoidea\\.org|capitalhospitals\\.org|czernik\\.org|aarems\\.org|fungatewhalers\\.com|claspedstabber\\.com)(/|$)"
        },
        "action": { "type": "block" }
      }
    ]
    """
    guard let store = WKContentRuleListStore.default() else {
        loadContent()
        return
    }
    store.compileContentRuleList(forIdentifier: "CloudTVAdFreeRules", encodedContentRuleList: rules) { ruleList, _ in
        DispatchQueue.main.async {
            if let ruleList {
                webView.configuration.userContentController.add(ruleList)
            }
            loadContent()
        }
    }
}

struct CloudPlayerWebView: UIViewRepresentable {
    let payload: String
    let isLive: Bool
    let onClose: () -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(payload: payload, onClose: onClose)
    }

    func makeUIView(context: Context) -> WKWebView {
        let content = WKUserContentController()
        let bridge = WKUserScript(
            source: "window.CloudTvNative={closePlayer:function(){window.webkit.messageHandlers.cloudTv.postMessage('close');}};",
            injectionTime: .atDocumentStart,
            forMainFrameOnly: true
        )
        content.addUserScript(bridge)
        content.add(context.coordinator, name: "cloudTv")

        let configuration = WKWebViewConfiguration()
        configuration.userContentController = content
        configuration.allowsInlineMediaPlayback = true
        configuration.allowsAirPlayForMediaPlayback = true
        configuration.allowsPictureInPictureMediaPlayback = true
        configuration.mediaTypesRequiringUserActionForPlayback = []

        let webView = WKWebView(frame: .zero, configuration: configuration)
        webView.backgroundColor = .black
        webView.isOpaque = false
        webView.scrollView.isScrollEnabled = false
        webView.navigationDelegate = context.coordinator
        webView.uiDelegate = context.coordinator

        let assetName = isLive ? "live-player" : "player"
        installCloudTVAdBlockRules(on: webView) {
            if let file = Bundle.main.url(forResource: assetName, withExtension: "html"),
               let html = try? String(contentsOf: file, encoding: .utf8) {
                webView.loadHTMLString(html, baseURL: URL(string: "https://cloudtv.store/"))
            } else {
                webView.loadHTMLString("<html><body style='background:#000;color:#fff;font:16px sans-serif'>Cloud TV player asset is missing.</body></html>", baseURL: URL(string: "https://cloudtv.store/"))
            }
        }
        return webView
    }

    func updateUIView(_ uiView: WKWebView, context: Context) {}

    final class Coordinator: NSObject, WKNavigationDelegate, WKUIDelegate, WKScriptMessageHandler {
        private let payload: String
        private let onClose: () -> Void
        private var delivered = false
        private var attempts = 0

        init(payload: String, onClose: @escaping () -> Void) {
            self.payload = payload
            self.onClose = onClose
        }

        func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage) {
            if message.name == "cloudTv" { onClose() }
        }

        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
            deliverPayload(to: webView)
        }

        private func deliverPayload(to webView: WKWebView) {
            guard !delivered else { return }
            let script = "(function(){try{if(!window.CloudPlayer||typeof window.CloudPlayer.open!=='function')return false;window.CloudPlayer.open(\(payload));return true;}catch(e){if(window.__CLOUD_TV_SHOW_ERROR)window.__CLOUD_TV_SHOW_ERROR('iOS player handoff failed: '+String(e));return false;}})()"
            webView.evaluateJavaScript(script) { [weak self, weak webView] result, _ in
                guard let self else { return }
                if let success = result as? Bool, success {
                    self.delivered = true
                } else if self.attempts < 80, let webView {
                    self.attempts += 1
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.1) {
                        self.deliverPayload(to: webView)
                    }
                } else if let webView {
                    webView.evaluateJavaScript("if(window.__CLOUD_TV_SHOW_ERROR)window.__CLOUD_TV_SHOW_ERROR('Cloud TV could not initialise the player. Please retry.');")
                }
            }
        }

        func webView(_ webView: WKWebView, decidePolicyFor navigationAction: WKNavigationAction, decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
            guard let url = navigationAction.request.url else {
                decisionHandler(.cancel)
                return
            }
            let scheme = (url.scheme ?? "").lowercased()
            if ["about", "blob", "data", "javascript"].contains(scheme) {
                decisionHandler(.allow)
                return
            }
            guard ["http", "https"].contains(scheme) else {
                UIApplication.shared.open(url)
                decisionHandler(.cancel)
                return
            }
            if navigationAction.targetFrame == nil {
                // Provider pages (Mega, Cloud TV channel resolvers, TurboEmbed, etc.)
                // frequently open the actual stream in a new window. Keep that window
                // inside the existing player surface instead of launching Safari.
                embedProviderURL(url, in: webView)
                decisionHandler(.cancel)
                return
            }
            if navigationAction.targetFrame?.isMainFrame == true {
                let host = (url.host ?? "").lowercased()
                if host != "cloudtv.store" && !host.hasSuffix(".cloudtv.store") {
                    // Some channel resolvers force a top-frame redirect. Re-host it
                    // in the player iframe so the modal and its close control remain.
                    embedProviderURL(url, in: webView)
                    decisionHandler(.cancel)
                    return
                }
            }
            decisionHandler(.allow)
        }

        private func embedProviderURL(_ url: URL, in webView: WKWebView) {
            guard let data = try? JSONSerialization.data(withJSONObject: url.absoluteString, options: [.fragmentsAllowed]),
                  let encodedURL = String(data: data, encoding: .utf8) else { return }
            let script = """
            (function(){
              const host = document.getElementById('playerWrapper') || document.getElementById('stage') || document.body;
              const old = host.querySelector('iframe[data-cloudtv-popup]');
              if (old) old.remove();
              const frame = document.createElement('iframe');
              frame.setAttribute('data-cloudtv-popup','1');
              frame.src = \(encodedURL);
              frame.title = 'Cloud TV provider player';
              frame.allow = 'autoplay; encrypted-media; picture-in-picture; fullscreen; clipboard-read; clipboard-write';
              frame.allowFullscreen = true;
              frame.setAttribute('webkitallowfullscreen','');
              frame.style.cssText = 'position:absolute;inset:0;width:100%;height:100%;border:0;background:#000;z-index:5';
              host.appendChild(frame);
            })();
            """
            webView.evaluateJavaScript(script, completionHandler: nil)
        }

        func webView(_ webView: WKWebView, createWebViewWith configuration: WKWebViewConfiguration, for navigationAction: WKNavigationAction, windowFeatures: WKWindowFeatures) -> WKWebView? {
            if let url = navigationAction.request.url {
                embedProviderURL(url, in: webView)
            }
            return nil
        }
    }
}

struct ProviderWebView: UIViewRepresentable {
    let url: URL
    func makeUIView(context: Context) -> WKWebView {
        let configuration = WKWebViewConfiguration()
        configuration.allowsInlineMediaPlayback = true
        configuration.allowsAirPlayForMediaPlayback = true
        configuration.allowsPictureInPictureMediaPlayback = true
        configuration.mediaTypesRequiringUserActionForPlayback = []
        let view = WKWebView(frame: .zero, configuration: configuration)
        view.backgroundColor = .black
        view.isOpaque = false
        view.scrollView.isScrollEnabled = false
        view.navigationDelegate = context.coordinator
        view.uiDelegate = context.coordinator
        installCloudTVAdBlockRules(on: view) {
            view.load(URLRequest(url: url, cachePolicy: .useProtocolCachePolicy, timeoutInterval: 25))
        }
        return view
    }
    func updateUIView(_ uiView: WKWebView, context: Context) {}
    func makeCoordinator() -> Coordinator { Coordinator() }

    final class Coordinator: NSObject, WKNavigationDelegate, WKUIDelegate {
        func webView(_ webView: WKWebView, createWebViewWith configuration: WKWebViewConfiguration, for navigationAction: WKNavigationAction, windowFeatures: WKWindowFeatures) -> WKWebView? {
            if navigationAction.targetFrame == nil, let url = navigationAction.request.url {
                UIApplication.shared.open(url)
            }
            return nil
        }
        func webView(_ webView: WKWebView, decidePolicyFor navigationAction: WKNavigationAction, decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
            guard let url = navigationAction.request.url else { decisionHandler(.cancel); return }
            if navigationAction.targetFrame == nil { UIApplication.shared.open(url); decisionHandler(.cancel); return }
            if let scheme = url.scheme?.lowercased(), !["http", "https", "about", "blob", "data"].contains(scheme) {
                UIApplication.shared.open(url); decisionHandler(.cancel); return
            }
            decisionHandler(.allow)
        }
    }
}
