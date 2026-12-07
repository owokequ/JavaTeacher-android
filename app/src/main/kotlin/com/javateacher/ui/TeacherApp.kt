package com.javateacher.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.javateacher.TeacherViewModel
import com.javateacher.core.LearningRepository
import com.javateacher.core.LearningRules
import com.javateacher.core.LearningState
import com.javateacher.core.Statistics
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

private enum class Destination(val title: String, val compactTitle: String, val glyph: NavGlyph) {
    Home("Сегодня", "Сегодня", NavGlyph.Home),
    Topics("Темы", "Темы", NavGlyph.Topics),
    Review("Повторение", "Повтор", NavGlyph.Review),
    Stats("Статистика", "Итоги", NavGlyph.Stats),
    Settings("Настройки", "Настройки", NavGlyph.Settings),
}

private enum class PageKind(val title: String) {
    Levels("Выбор уровня"), Diagnostic("Входная диагностика"), Topic("Тема"), Theory("Теория"),
    Tasks("Задания темы"), Study("Практика"), Marks("Заметки и отметки"), Note("Заметка к заданию"),
}

private data class PageRoute(val kind: PageKind, val itemId: String? = null) {
    init {
        require((itemId != null) == (kind in setOf(PageKind.Topic, PageKind.Theory, PageKind.Tasks, PageKind.Note)))
    }
}

private val pagesSaver = listSaver<List<PageRoute>, String>(
    save = { routes -> routes.flatMap { listOf(it.kind.name, it.itemId.orEmpty()) } },
    restore = { encoded ->
        encoded.chunked(2).mapNotNull { pair ->
            val kind = PageKind.entries.find { it.name == pair[0] }
            val id = pair.getOrNull(1)?.ifEmpty { null }
            kind?.let { runCatching { PageRoute(it, id) }.getOrNull() }
        }
    },
)

private class StatisticsRequest(val state: LearningState, val date: LocalDate)
private val statisticsDispatcher = Dispatchers.Default.limitedParallelism(1)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TeacherApp(model: TeacherViewModel, reviewLaunches: StateFlow<Int>) {
    val state by model.state.collectAsStateWithLifecycle()
    val ready by model.ready.collectAsStateWithLifecycle()
    val feedback by model.feedback.collectAsStateWithLifecycle()
    val reminderLaunch by reviewLaunches.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var tab by rememberSaveable { mutableStateOf(Destination.Home.name) }
    var pages by rememberSaveable(stateSaver = pagesSaver) { mutableStateOf(emptyList<PageRoute>()) }
    var navigationMutationPending by remember { mutableStateOf(false) }
    val today by produceState(LocalDate.now()) {
        while (true) {
            value = LocalDate.now()
            delay(10_000)
        }
    }

    fun navigate(change: () -> Unit) {
        val fromTab = tab
        val fromPages = pages
        model.flushDraft { if (tab == fromTab && pages == fromPages) change() }
    }

    fun select(destination: Destination) = navigate {
        tab = destination.name
        pages = emptyList()
    }

    fun push(page: PageRoute) = navigate {
        if (pages.lastOrNull() != page) pages = pages + page
    }

    fun back() = navigate {
        if (pages.isNotEmpty()) pages = pages.dropLast(1)
        else tab = Destination.Home.name
    }

    fun afterAction(navigation: () -> Unit, action: suspend LearningRepository.() -> Unit) {
        if (navigationMutationPending) return
        navigationMutationPending = true
        val fromTab = tab
        val fromPages = pages
        model.run(onSuccess = { if (tab == fromTab && pages == fromPages) navigation() },
            onComplete = { navigationMutationPending = false }, action = action)
    }

    LaunchedEffect(reminderLaunch) {
        if (reminderLaunch > 0) {
            if (pages.lastOrNull()?.kind == PageKind.Note) {
                snackbar.showSnackbar("Сохраните заметку, затем откройте повторение.")
            } else select(Destination.Review)
        }
    }
    LaunchedEffect(feedback) {
        feedback?.let {
            snackbar.showSnackbar(it, withDismissAction = true)
            model.dismissFeedback()
        }
    }
    LaunchedEffect(state.notice) {
        state.notice?.let {
            snackbar.showSnackbar(it, withDismissAction = true)
            model.run { clearNotice() }
        }
    }
    val course = state.course
    val hasLevel = state.settings.levelId != null
    val activeTab = Destination.valueOf(tab)
    val page = pages.lastOrNull()
    val itemId = page?.itemId
    val title = page?.kind?.title ?: if (course == null || activeTab == Destination.Home) "Java Teacher" else activeTab.title
    // Draft changes do not invalidate statistics. Hashing a large course/history runs off the UI thread.
    val statsRequest = remember(course, state.attempts, state.statuses, state.reviews,
        state.session?.id, state.settings.dailyGoal, today) { StatisticsRequest(state, today) }
    val statsResult by produceState<Pair<StatisticsRequest, Statistics>?>(null, statsRequest) {
        value = statsRequest to withContext(statisticsDispatcher) {
            LearningRules.statistics(statsRequest.state, statsRequest.date)
        }
    }
    val currentStatistics = statsResult?.takeIf { it.first === statsRequest }?.second
    val statistics = currentStatistics ?: remember(today) { LearningRules.statistics(LearningState(), today) }
    val needsStatistics = page?.kind == PageKind.Topic || (page == null && when (activeTab) {
        Destination.Home -> hasLevel
        Destination.Topics, Destination.Review, Destination.Stats -> true
        Destination.Settings -> false
    })
    val canGoBack = pages.isNotEmpty() || activeTab != Destination.Home
    val showNavigation = (hasLevel || course == null) && page == null
    BackHandler(enabled = canGoBack) { back() }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val showRail = maxWidth >= 720.dp && showNavigation
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            title,
                            style = if (title == "Java Teacher") wordmarkStyle else MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                    navigationIcon = {
                        if (pages.isNotEmpty()) IconButton(onClick = ::back) {
                            OptionIcon(NavGlyph.Back, "Назад")
                        }
                    },
                )
            },
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                if (showNavigation && !showRail) {
                    WorkbookDock(activeTab, ::select)
                }
            },
        ) { padding ->
            Row(
                Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                    .imePadding(),
            ) {
                if (showRail) {
                    NavigationRail(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Destination.entries.forEach { destination ->
                            NavigationRailItem(
                                selected = activeTab == destination,
                                onClick = { select(destination) },
                                icon = { OptionIcon(destination.glyph, destination.title) },
                                label = { Text(destination.compactTitle) },
                                colors = NavigationRailItemDefaults.colors(
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    selectedTextColor = MaterialTheme.colorScheme.onSurface,
                                ),
                            )
                        }
                    }
                }
                key(activeTab, page) {
                    Box(Modifier.weight(1f).fillMaxHeight().then(entranceMotion())) {
                        if (!ready && course == null) {
                            Page {
                                Title("Java Teacher")
                                if (feedback == null) {
                                    LinearProgressIndicator(Modifier.fillMaxWidth())
                                    Muted("Загружаем учебный курс…")
                                }
                                SecondaryAction("Повторить загрузку") { model.reload() }
                            }
                        } else if (activeTab == Destination.Settings && page == null) {
                            SettingsPage(model, state, onMarks = { push(PageRoute(PageKind.Marks)) }, onLevel = { push(PageRoute(PageKind.Levels)) },
                                onDiagnostic = { push(PageRoute(PageKind.Diagnostic)) }, onReset = { select(Destination.Home) })
                        } else if (course == null) {
                            Page {
                                Title("Курс недоступен")
                                Muted("Загрузите файл курса в настройках или повторите загрузку встроенного курса.")
                                PrimaryAction("Открыть настройки") { select(Destination.Settings) }
                                SecondaryAction("Повторить загрузку") { model.reload() }
                            }
                        } else if (needsStatistics && currentStatistics == null) {
                            Page {
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                                Muted("Обновляем статистику…")
                            }
                        } else when (page?.kind) {
                            PageKind.Levels -> LevelPage(course, state.settings.levelId) { levelId ->
                                afterAction({ select(Destination.Home) }) { chooseLevel(levelId) }
                            }
                            PageKind.Diagnostic -> DiagnosticPage(model, state, course, { push(PageRoute(PageKind.Levels)) }) { levelId ->
                                afterAction({ select(Destination.Home) }) { chooseLevel(levelId) }
                            }
                            PageKind.Topic -> course.topics.find { it.id == itemId }?.let { topic ->
                                TopicPage(topic, statistics.topicProgress[topic.id], onTheory = { push(PageRoute(PageKind.Theory, topic.id)) },
                                    onTasks = { push(PageRoute(PageKind.Tasks, topic.id)) }) { format ->
                                    afterAction({ push(PageRoute(PageKind.Study)) }) { startStudy(topicId = topic.id, format = format) }
                                }
                            } ?: MissingTask(::back)
                            PageKind.Theory -> course.topics.find { it.id == itemId }?.let { TheoryPage(it) }
                                ?: MissingTask(::back)
                            PageKind.Tasks -> course.topics.find { it.id == itemId }?.let { topic ->
                                TasksPage(course, topic, state) { task ->
                                    afterAction({ push(PageRoute(PageKind.Study)) }) { startStudy(topicId = topic.id, format = task.format, taskId = task.id) }
                                }
                            } ?: MissingTask(::back)
                            PageKind.Study -> StudyPage(model, state, course, onCatalog = { select(Destination.Topics) },
                                onNextTopic = { next -> navigate { tab = Destination.Topics.name; pages = listOf(PageRoute(PageKind.Topic, next)) } },
                                onNote = { taskId -> push(PageRoute(PageKind.Note, taskId)) })
                            PageKind.Marks -> MarksPage(course, state, onNote = { push(PageRoute(PageKind.Note, it)) }) { task ->
                                afterAction({ push(PageRoute(PageKind.Study)) }) { startStudy(topicId = task.topicId, format = task.format, taskId = task.id) }
                            }
                            PageKind.Note -> NotePage(model, course, state, itemId.orEmpty()) {
                                if (tab == activeTab.name && pages.lastOrNull() == page) back()
                            }
                            null -> when (activeTab) {
                                Destination.Home -> if (hasLevel) {
                                    HomePage(state, course, statistics, onContinue = {
                                        val session = state.session
                                        if (session?.finished == true && statistics.dueReviews > 0) {
                                                afterAction({ push(PageRoute(PageKind.Study)) }) { startStudy(reviewsOnly = true) }
                                        } else if (session?.step == null) {
                                                afterAction({ push(PageRoute(PageKind.Study)) }) { continueStudy() }
                                            } else push(PageRoute(PageKind.Study))
                                    }, onReview = { select(Destination.Review) })
                                } else {
                                    WelcomePage(
                                        onBasics = {
                                            model.run { chooseLevel(course.levels.minBy { it.order }.id) }
                                        },
                                            onDiagnostic = { push(PageRoute(PageKind.Diagnostic)) },
                                            onLevel = { push(PageRoute(PageKind.Levels)) },
                                        onSettings = { select(Destination.Settings) },
                                    )
                                }
                                Destination.Topics -> CatalogPage(course, statistics) { push(PageRoute(PageKind.Topic, it)) }
                                Destination.Review -> ReviewPage(course, state, statistics, today, onStudy = { resume ->
                                    if (!resume) afterAction({ push(PageRoute(PageKind.Study)) }) { startStudy(reviewsOnly = true) }
                                    else if (state.session?.step == null) afterAction({ push(PageRoute(PageKind.Study)) }) { continueStudy() }
                                    else push(PageRoute(PageKind.Study))
                                })
                                Destination.Stats -> StatisticsPage(course, statistics)
                                Destination.Settings -> Unit
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkbookDock(activeTab: Destination, onSelect: (Destination) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.displayCutout).only(
                WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
            ))
            .padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            Modifier.widthIn(max = 540.dp).fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge,
            color = colors.surfaceContainerLowest,
            border = BorderStroke(1.dp, colors.outlineVariant),
        ) {
            NavigationBar(containerColor = colors.surfaceContainerLowest, windowInsets = WindowInsets(0, 0, 0, 0)) {
                Destination.entries.forEach { destination ->
                    val selected = activeTab == destination
                    val indicatorAlpha by animateFloatAsState(
                        targetValue = if (selected) 1f else 0f,
                        animationSpec = tween(140),
                        label = "Dock selection",
                    )
                    NavigationBarItem(
                        selected = selected,
                        onClick = { onSelect(destination) },
                        icon = {
                            Box(
                                Modifier.size(30.dp)
                                    .background(colors.primaryContainer.copy(alpha = indicatorAlpha), CircleShape)
                                    .border(1.25.dp, colors.primary.copy(alpha = indicatorAlpha), CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                OptionIcon(destination.glyph, destination.title)
                            }
                        },
                        label = {
                            Text(
                                destination.compactTitle, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        },
                        colors = NavigationBarItemDefaults.colors(
                            indicatorColor = Color.Transparent,
                            selectedIconColor = colors.onPrimaryContainer,
                            selectedTextColor = colors.onSurface,
                            unselectedIconColor = colors.onSurfaceVariant,
                            unselectedTextColor = colors.onSurfaceVariant,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
internal fun entranceMotion(lift: Dp = 0.dp): Modifier {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(progress) {
        progress.animateTo(1f, tween(170, easing = LinearOutSlowInEasing))
    }
    return Modifier.graphicsLayer {
        alpha = 0.7f + 0.3f * progress.value
        translationY = lift.toPx() * (1f - progress.value)
    }
}

@Composable
internal fun MissingTask(onBack: () -> Unit) {
    Page {
        Title("Задание недоступно")
        Muted("В текущем выпуске курса нет этого материала.")
        SecondaryAction("Назад", onClick = onBack)
    }
}

