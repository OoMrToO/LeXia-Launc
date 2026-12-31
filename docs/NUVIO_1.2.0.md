# NuvioTV 1.2.0 karşılaştırması (31 Aralık)

Bizdeki her Nuvio dosyası 1.2.0 etiketiyle (`b1033f1ab`) satır satır karşılaştırıldı. Aşağıda **hâlâ farklı olan bütün dosyalar** var;
sayı, 1.2.0'da olup bizde olmayan satırdır (yorum ve import sayılmaz; bir bölümü LeXia'nın bilerek değiştirdiği satırlar).
Sonraki taramada yalnızca 1.2.0'dan sonraki değişikliklere bakılır; buradakiler yeniden önerilmez.

Alınanlar ve nedenleri: `docs/HISTORY.md`, "Nuvio taraması 5".

Bakılıp alınmayan özellikler: sesi dinleyerek altyazı eşleme (74 MB model, TV'yi yorar) · hızlandırılmış altyazı eşleme (yeniden yazım) ·
DTS-HD/DTS:X ayıklama (özel ses sistemi ister) · Dolby Vision L5 ve sarma · ClearKey · yüzdeyle sürdürme (LeXia dakikayla sürdürür) ·
MPV'nin reddedilen kaynağı oynatıcı kimliğiyle denemesi (LeXia adresi önceden çözer) · geri tampon (varsayılanı 0, etkisiz) ·
bu ekranların parçalı çizimi (LeXia'nın kendi oynatıcı görünümü var) · CloudStream eklentileri (Reddedilenler).

## Trakt, Simkl, hesap, eşitleme, parti, öneri kanalı: LeXia'da yok ya da kendi kaydı var
- `ui/screens/player/autosync/AutoSyncTimelineRetime.kt` 1325
- `core/player/ExternalPlaybackTracker.kt` 857
- `ui/screens/player/autosync/AutomaticSubtitleSync.kt` 600
- `core/auth/AuthManager.kt` 533
- `ui/screens/player/autosync/AutoSyncSubtitleCueParser.kt` 485
- `core/party/PartyRepository.kt` 481
- `ui/screens/player/autosync/EmbeddedSubtitleTimelineLoader.kt` 383
- `data/local/WatchedSeriesStateHolder.kt` 279
- `data/local/ProfileDataStoreFactory.kt` 194
- `ui/screens/player/autosync/AutoSyncSubtitleTextRetimer.kt` 157
- `core/recommendations/TvRecommendationManager.kt` 135
- `ui/screens/player/autosync/AutoSyncSyncedLabel.kt` 112
- `core/profile/ProfileManager.kt` 111
- `ui/screens/player/autosync/AutoSyncAssDialogueFilter.kt` 97
- `ui/screens/player/autosync/AutoSyncSampledReferenceAligner.kt` 91
- `core/sync/AddonSyncService.kt` 80
- `core/sync/PluginSyncService.kt` 65
- `ui/screens/player/autosync/AutoSyncTimelineTimeMapper.kt` 62
- `data/repository/TraktEpisodeMapping.kt` 53
- `ui/screens/player/autosync/AutoSyncSidecarBridge.kt` 33
- `data/local/TraktSettingsDataStore.kt` 30
- `core/tracking/TrackingWrites.kt` 23
- `ui/screens/player/autosync/AutoSyncDelayPreflight.kt` 17
- `ui/screens/player/autosync/AutoSyncReferenceConsistency.kt` 15
- `ui/screens/player/PlayerScrobblePolicy.kt` 13
- `core/tracking/TrackingScrobbleCoordinator.kt` 10
- `domain/repository/WatchProgressRepository.kt` 8
- `ui/screens/player/autosync/AutoSyncPreferences.kt` 4
- `ui/screens/player/PlayerRuntimeControllerScrobble.kt` 4
- `domain/model/WatchProgress.kt` 4
- `data/simkl/SimklAuthModels.kt` 3
- `ui/screens/player/autosync/SubtitleLanguageMatching.kt` 2
- `domain/model/LibraryModels.kt` 2
- `core/party/PartyModels.kt` 2
- `ui/screens/player/autosync/AutoSyncPlayerContracts.kt` 1
- `ui/screens/player/PostPlayRecommendationState.kt` 1
- `ui/screens/player/PlayerRuntimeControllerParty.kt` 1
- `core/tracking/TrackingProvider.kt` 1

## Torrent, Usenet, debrid, medya sunucusu: LeXia'da yok ya da kullanılmıyor
- `core/torrent/TorrentService.kt` 382
- `ui/screens/player/PlayerRuntimeControllerObservers.kt` 33
- `data/mediaserver/ServerModels.kt` 32
- `core/debrid/DebridStreamFormatterDefaults.kt` 22
- `data/local/DebridSettingsDataStore.kt` 5
- `ui/screens/player/PlayerRuntimeControllerServer.kt` 4
- `core/server/RepositoryWebPage.kt` 4
- `domain/model/DebridSettings.kt` 2
- `ui/screens/player/PlayerRuntimeControllerTorrent.kt` 1
- `data/mediaserver/ServerMessages.kt` 1
- `core/torrent/TorrentSettings.kt` 1
- `core/network/StreamSpeedTester.kt` 1

## Altyazı eşleme (AutoSync) yeniden yazımı: 4000+ satır, çalışan sistemi bozabilir; yalnızca hata düzeltmeleri alındı
- `ui/screens/player/PlayerRuntimeControllerAutomaticSubtitleSync.kt` 510

## Fragman: LeXia'nın kendi YouTube oynatıcısı kullanılır
- `data/trailer/InAppYouTubeExtractor.kt` 671
- `data/trailer/TrailerPlaybackSource.kt` 27
- `data/local/TrailerSettingsDataStore.kt` 7
- `core/streams/YouTubeStreamResolver.kt` 1

## Ekran görünümü: yerinde LeXia'nın görünümü var
- `ui/screens/player/PlayerDebugStatsOverlay.kt` 166
- `ui/screens/player/SubtitleSelectionOverlay.kt` 137
- `ui/components/Skeletons.kt` 60
- `ui/screens/detail/EpisodeOptionsOverlay.kt` 56
- `ui/screens/player/SubtitleStyleSidePanel.kt` 29
- `ui/screens/player/PauseOverlay.kt` 28
- `ui/screens/player/StyledSubtitleOverlay.kt` 27
- `ui/util/BlurTransformation.kt` 23
- `ui/screens/player/SkipIntroButton.kt` 22
- `ui/components/Synopsis.kt` 18
- `ui/util/TextDirectionUtils.kt` 15
- `ui/components/StreamBadgeChips.kt` 15
- `ui/util/LanguageUtils.kt` 12
- `ui/screens/player/StreamInfoOverlay.kt` 11
- `ui/screens/player/EpisodesSidePanel.kt` 7
- `ui/screens/player/AudioSelectionOverlay.kt` 6
- `ui/components/MDBListRatingsRow.kt` 6
- `ui/screens/player/PostPlayRecommendationOverlay.kt` 4
- `ui/screens/player/PostPlayRecommendationController.kt` 4
- `ui/screens/player/PostPlayOverlay.kt` 4
- `ui/screens/player/PlayerOverlayScaffold.kt` 3
- `ui/screens/player/SubtitleTimingDialog.kt` 2
- `ui/screens/ambient/AmbientIdleController.kt` 2
- `ui/util/HeroMetadataFormatter.kt` 1
- `ui/screens/player/StreamSourcesSidePanel.kt` 1
- `ui/screens/player/StreamComponents.kt` 1
- `ui/screens/player/NextEpisodeEndPromptOverlay.kt` 1

## Altyazı biçimi, yazı tipi, sağdan sola yazı: kullanıcının işine yarayan parçası alındı, kalanı Nuvio ayarlarına bağlı
- `ui/screens/player/PlayerSubtitleRtlFix.kt` 1083
- `ui/screens/player/StyledSubtitle.kt` 59
- `core/player/SubtitleFonts.kt` 49
- `ui/screens/player/PlayerSidecarSubtitles.kt` 39
- `ui/screens/player/StyledSubtitlePresenter.kt` 36
- `ui/screens/player/MpvSubtitleText.kt` 32
- `ui/screens/player/PlayerSubtitleUtils.kt` 13
- `core/player/SubtitleCharsetDetector.kt` 11
- `ui/screens/player/PlayerLibassCompat.kt` 9
- `ui/screens/player/PlayerRuntimeControllerSubtitleTiming.kt` 3
- `domain/model/Subtitle.kt` 2
- `data/remote/dto/SubtitleResponseDto.kt` 1
- `core/player/SubtitleFileCache.kt` 1

## Dolby Vision ve DTS-HD ayıklama: yalnızca özel cihazlar ve ses sistemleri
- `core/player/DolbyVisionExtractorsFactory.kt` 215
- `core/player/dvmkv/MatroskaExtractor.java` 131
- `core/player/DolbyVisionMatroskaTransformer.kt` 117
- `core/player/DoviBridge.kt` 68
- `core/player/dvmkv/DtsUtil.java` 19
- `ui/screens/player/NuvioAssMatroskaExtractor.kt` 1

## MPV (yedek oynatıcı) yenilikleri: yeni MPV kütüphanesine bağlı
- `ui/screens/player/NuvioMpvSurfaceView.kt` 128
- `ui/screens/player/PlayerRuntimeControllerMpv.kt` 33
- `ui/screens/player/PlayerRuntimeControllerMpvEvents.kt` 26
- `ui/screens/player/MpvStartupWatchdogPolicy.kt` 15
- `ui/screens/player/PlayerRuntimeControllerEngineFailover.kt` 6
- `ui/screens/player/HardwareVideoDecoderSelector.kt` 5

## Bilgi, eklenti ve kaynak modelleri: ClearKey, liste ve puan alanları; LeXia kendi listesini kullanır
- `ui/screens/player/PlayerRuntimeControllerStreams.kt` 170
- `data/local/PlayerSettingsDataStore.kt` 127
- `data/repository/StreamRepositoryImpl.kt` 70
- `core/plugin/PluginManager.kt` 69
- `data/mapper/MetaMapper.kt` 45
- `data/local/StreamLinkCacheDataStore.kt` 42
- `domain/model/Stream.kt` 41
- `data/mapper/MetadataFieldMappers.kt` 41
- `data/repository/AddonRepositoryImpl.kt` 32
- `domain/model/Meta.kt` 31
- `data/repository/MetaRepositoryImpl.kt` 29
- `data/remote/api/TmdbApi.kt` 24
- `core/player/StreamAutoPlaySelector.kt` 24
- `core/tmdb/TmdbMetadataService.kt` 15
- `data/remote/dto/MetaResponseDto.kt` 13
- `core/util/EpisodeReleaseDateParser.kt` 13
- `domain/model/Addon.kt` 11
- `data/mapper/StreamMapper.kt` 7
- `core/plugin/PluginRuntime.kt` 7
- `data/remote/dto/StreamResponseDto.kt` 6
- `data/local/DeviceLocalPlayerPreferences.kt` 5
- `domain/model/Plugin.kt` 4
- `domain/model/ContentType.kt` 4
- `data/local/TmdbSettingsDataStore.kt` 4
- `data/remote/api/AddonApi.kt` 3
- `domain/repository/StreamRepository.kt` 2
- `domain/repository/AddonRepository.kt` 2
- `core/streams/PlaybackAvailability.kt` 2
- `domain/repository/MetaRepository.kt` 1
- `domain/model/TmdbSettings.kt` 1
- `domain/model/MetaPreview.kt` 1
- `data/local/PluginDataStore.kt` 1
- `core/plugin/PluginEpisodeRequestRules.kt` 1
- `core/network/IPv4FirstDns.kt` 1
- `core/build/AppFeaturePolicy.kt` 1

## Kalanlar: oynatıcı çekirdeği (yukarıdaki özelliklerin bağlantıları) ve uygulama kurulumu
- `ui/screens/player/PlayerScreen.kt` 288
- `ui/screens/player/PlayerRuntimeControllerPlaybackEvents.kt` 229
- `ui/screens/player/PlayerRuntimeControllerInitialization.kt` 115
- `NuvioApplication.kt` 102
- `ui/screens/player/PlayerMediaSourceFactory.kt` 86
- `ui/screens/player/PlayerRuntimeControllerErrorRecovery.kt` 50
- `ui/screens/player/PlayerRuntimeController.kt` 43
- `core/player/BitrateAwareLoadControl.kt` 43
- `ui/screens/player/PlayerPlaybackNetworking.kt` 40
- `ui/screens/player/PlayerUiState.kt` 30
- `ui/screens/player/PlayerRuntimeControllerChapters.kt` 24
- `ui/screens/player/PlayerRuntimeControllerSourceFallback.kt` 9
- `ui/screens/player/PlayerViewModel.kt` 8
- `ui/screens/player/PlayerRuntimeControllerTrackSelection.kt` 7
- `ui/screens/player/PlayerRuntimeControllerLifecycle.kt` 6
- `ui/screens/player/MatroskaChapterLoader.kt` 6
- `ui/screens/player/LastPlaybackDiagnostics.kt` 6
- `ui/screens/player/PlayerNavigationArgs.kt` 4
- `ui/screens/player/PlayerRuntimeControllerStartup.kt` 3
- `ui/screens/player/PlayerRuntimeControllerMetadata.kt` 3
- `ui/screens/player/NuvioExoPlayerPerformanceHelper.kt` 3
- `ui/screens/player/PlayerRuntimeControllerTracks.kt` 2
- `core/player/FrameRateUtils.kt` 2
- `ui/screens/player/RedirectPinningDataSource.kt` 1
- `ui/screens/player/PlayerStreamRouteState.kt` 1
- `ui/screens/player/PlayerRuntimeControllerAfrPreflight.kt` 1
- `ui/screens/player/CustomDefaultTrackNameProvider.kt` 1
