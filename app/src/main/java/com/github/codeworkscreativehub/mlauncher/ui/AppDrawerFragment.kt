/**
 * The view for the list of all the installed applications.
 */

package com.github.codeworkscreativehub.mlauncher.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.UserHandle
import android.os.UserManager
import android.text.Spannable
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AnimationUtils
import android.view.inputmethod.InputMethodManager
import android.widget.RelativeLayout
import android.widget.TextView
import androidx.annotation.RequiresApi
import androidx.appcompat.widget.SearchView
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.LiveData
import androidx.lifecycle.MediatorLiveData
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.ViewModelProvider
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.github.codeworkscreativehub.fork.DrawerLaunchHistory
import com.github.codeworkscreativehub.fork.DrawerSearchBar
import com.github.codeworkscreativehub.fork.sortDrawerByUsage
import com.github.codeworkscreativehub.common.getLocalizedString
import com.github.codeworkscreativehub.common.hasSoftKeyboard
import com.github.codeworkscreativehub.common.isGestureNavigationEnabled
import com.github.codeworkscreativehub.common.isSystemApp
import com.github.codeworkscreativehub.common.searchCustomSearchEngine
import com.github.codeworkscreativehub.common.searchOnPlayStore
import com.github.codeworkscreativehub.common.showShortToast
import com.github.codeworkscreativehub.mlauncher.MainViewModel
import com.github.codeworkscreativehub.mlauncher.R
import com.github.codeworkscreativehub.mlauncher.data.AppCategory
import com.github.codeworkscreativehub.mlauncher.data.AppListItem
import com.github.codeworkscreativehub.mlauncher.data.Constants
import com.github.codeworkscreativehub.mlauncher.data.Constants.AppDrawerFlag
import com.github.codeworkscreativehub.mlauncher.data.ContactListItem
import com.github.codeworkscreativehub.mlauncher.data.Prefs
import com.github.codeworkscreativehub.mlauncher.databinding.FragmentAppDrawerBinding
import com.github.codeworkscreativehub.mlauncher.helper.ChineseSortHelper
import com.github.codeworkscreativehub.mlauncher.helper.emptyString
import com.github.codeworkscreativehub.mlauncher.helper.getHexForOpacity
import com.github.codeworkscreativehub.mlauncher.helper.hasContactsPermission
import com.github.codeworkscreativehub.mlauncher.helper.ismlauncherDefault
import com.github.codeworkscreativehub.mlauncher.helper.openAppInfo
import com.github.codeworkscreativehub.mlauncher.helper.utils.PrivateSpaceManager
import com.github.codeworkscreativehub.mlauncher.ui.adapter.AppDrawerAdapter
import com.github.codeworkscreativehub.mlauncher.ui.adapter.ContactDrawerAdapter

class AppDrawerFragment : BaseFragment() {

    private lateinit var prefs: Prefs
    private lateinit var drawerSearchBar: DrawerSearchBar
    private lateinit var appsAdapter: AppDrawerAdapter
    private lateinit var contactsAdapter: ContactDrawerAdapter
    private var drawerProfile = "SYSTEM"
    private var drawerSnapshot: Map<String, List<AppListItem>>? = null
    private var drawerLoadFailed = false
    private var useUsageOrder = false

    private var _binding: FragmentAppDrawerBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentAppDrawerBinding.inflate(inflater, container, false)
        prefs = Prefs(requireContext())
        return binding.root
    }


    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    @SuppressLint("RtlHardcoded")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        if (prefs.firstSettingsOpen) {
            prefs.firstSettingsOpen = false
        }

        ViewCompat.setOnApplyWindowInsetsListener(binding.mainLayout) { _, insets ->
            val imeInsets = insets.getInsets(WindowInsetsCompat.Type.ime())

            // Adjust menuView & sidebarContainer
            val menuParams = binding.menuView.layoutParams as ViewGroup.MarginLayoutParams
            menuParams.bottomMargin = resources.getDimensionPixelSize(R.dimen.bottom_margin_3_button_nav) + imeInsets.bottom
            binding.menuView.layoutParams = menuParams

            insets
        }

        // Check if device is using gesture navigation or 3-button navigation
        val isGestureNav = isGestureNavigationEnabled(requireContext())

        binding.apply {
            val params = menuView.layoutParams as ViewGroup.MarginLayoutParams
            if (isGestureNav) {
                params.bottomMargin = resources.getDimensionPixelSize(R.dimen.bottom_margin_gesture_nav) // or just in px
            } else {
                params.bottomMargin = resources.getDimensionPixelSize(R.dimen.bottom_margin_3_button_nav) // or just in px
            }
            menuView.layoutParams = params

            val layoutParams = sidebarContainer.layoutParams as RelativeLayout.LayoutParams

            // Clear old alignment rules
            layoutParams.removeRule(RelativeLayout.ALIGN_PARENT_START)
            layoutParams.removeRule(RelativeLayout.ALIGN_PARENT_END)

            // Apply new alignment based on prefs
            when (prefs.drawerAlignment) {
                Constants.Gravity.Left -> layoutParams.addRule(RelativeLayout.ALIGN_PARENT_END)
                Constants.Gravity.Center,
                Constants.Gravity.Right -> layoutParams.addRule(RelativeLayout.ALIGN_PARENT_START)
            }

            sidebarContainer.layoutParams = layoutParams

            menuView.displayedChild = 0

            mainLayout.setOnClickListener {
                appsAdapter.closeOpenedMenu()
            }
        }

        drawerSearchBar = DrawerSearchBar(requireContext(), binding, prefs)
        drawerSearchBar.attach()

        // Retrieve the letter key code from arguments
        val letterKeyCode = arguments?.getInt("letterKeyCode", -1)
        if (letterKeyCode != null && letterKeyCode != -1) {
            val letterToChar = convertKeyCodeToLetter(letterKeyCode)
            val searchTextView = binding.search.findViewById<TextView>(R.id.search_src_text)
            searchTextView.text = letterToChar.toString()
        }

        val backgroundColor = getHexForOpacity(prefs)
        binding.mainLayout.setBackgroundColor(backgroundColor)

        val flagString = arguments?.getString("flag", AppDrawerFlag.LaunchApp.toString())
            ?: AppDrawerFlag.LaunchApp.toString()
        val flag = AppDrawerFlag.valueOf(flagString)
        val n = arguments?.getInt("n", 0) ?: 0

        val profileType: String = arguments?.getString("profileType", "SYSTEM") ?: "SYSTEM"
        drawerProfile = profileType
        drawerSnapshot = null
        drawerLoadFailed = false
        useUsageOrder = flag == AppDrawerFlag.LaunchApp && prefs.sortDrawerByUsage

        when (flag) {
            AppDrawerFlag.SetDoubleTap,
            AppDrawerFlag.SetShortSwipeRight,
            AppDrawerFlag.SetShortSwipeLeft,
            AppDrawerFlag.SetShortSwipeUp,
            AppDrawerFlag.SetShortSwipeDown,
            AppDrawerFlag.SetLongSwipeRight,
            AppDrawerFlag.SetLongSwipeLeft,
            AppDrawerFlag.SetLongSwipeUp,
            AppDrawerFlag.SetLongSwipeDown,
            AppDrawerFlag.SetClickClock,
            AppDrawerFlag.SetAppUsage,
            AppDrawerFlag.SetClickDate,
            AppDrawerFlag.SetFloating -> {
            }

            AppDrawerFlag.SetHomeApp -> setupClearHomeButton(n)


            else -> {}
        }

        val viewModel = activity?.run {
            ViewModelProvider(this)[MainViewModel::class.java]
        } ?: throw Exception("Invalid Activity")

        val combinedScrollMaps = MediatorLiveData<Pair<Map<String, Int>, Map<String, Int>>>()

        combinedScrollMaps.addSource(viewModel.appScrollMap) { appMap ->
            combinedScrollMaps.value = Pair(appMap, viewModel.contactScrollMap.value ?: emptyMap())
        }
        combinedScrollMaps.addSource(viewModel.contactScrollMap) { contactMap ->
            combinedScrollMaps.value = Pair(viewModel.appScrollMap.value ?: emptyMap(), contactMap)
        }

        combinedScrollMaps.observe(viewLifecycleOwner) { (appMap, contactMap) ->
            binding.azSidebar.onLetterSelected = { section ->
                when (binding.menuView.displayedChild) {
                    0 -> {
                        if (flag == AppDrawerFlag.LaunchApp) {
                            val index = appsAdapter.appFilteredList.indexOfFirst { app ->
                                appSection(app) == section
                            }
                            if (index >= 0) binding.appsRecyclerView.scrollToPosition(index)
                        } else {
                            appMap[section]?.let(binding.appsRecyclerView::scrollToPosition)
                        }
                    }

                    1 -> contactMap[section]?.let { index ->
                        binding.contactsRecyclerView.smoothScrollToPosition(index)
                    }
                }
            }
        }


        val gravity = when (Prefs(requireContext()).drawerAlignment) {
            Constants.Gravity.Left -> Gravity.LEFT
            Constants.Gravity.Center -> Gravity.CENTER
            Constants.Gravity.Right -> Gravity.RIGHT
        }

        val appAdapter = context?.let {
            parentFragment?.let { fragment ->
                AppDrawerAdapter(
                    it,
                    fragment,
                    flag,
                    gravity,
                    appClickListener(viewModel, flag, n),
                    appDeleteListener(),
                    this.appRenameListener(),
                    this.appTagListener(),
                    appShowHideListener(),
                    appInfoListener()
                )
            }
        }

        val contactAdapter = context?.let {
            parentFragment?.let { _ ->
                ContactDrawerAdapter(
                    it,
                    gravity,
                    contactClickListener(viewModel, n)
                )
            }
        }

        appAdapter?.let { appsAdapter = it }
        contactAdapter?.let { contactsAdapter = it }

        val searchTextView = binding.search.findViewById<TextView>(R.id.search_src_text)

        val textSize = prefs.appSize.toFloat()
        searchTextView.textSize = textSize

        if (appAdapter != null && contactAdapter != null) {
            initViewModel(flag, viewModel, appAdapter, contactAdapter)
        }

        binding.appsRecyclerView.layoutManager = drawerSearchBar.layoutManager()
        binding.contactsRecyclerView.layoutManager = drawerSearchBar.layoutManager()
        binding.azSidebar.reversed = drawerSearchBar.atBottom
        binding.appsRecyclerView.adapter = appAdapter
        binding.contactsRecyclerView.adapter = contactAdapter

        var lastSectionLetter: String? = null

        binding.appsRecyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            var onTop = false

            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                val layoutManager = recyclerView.layoutManager as? LinearLayoutManager ?: return
                val itemCount = layoutManager.itemCount
                if (itemCount == 0) return

                val firstVisible = layoutManager.findFirstVisibleItemPosition()
                val lastVisible = layoutManager.findLastVisibleItemPosition()
                if (firstVisible == RecyclerView.NO_POSITION || lastVisible == RecyclerView.NO_POSITION) return

                val position = when {
                    firstVisible <= 1 -> firstVisible
                    lastVisible >= itemCount - 2 -> lastVisible
                    else -> (firstVisible + lastVisible) / 2
                }.coerceIn(0, itemCount - 1)

                if (flag == AppDrawerFlag.LaunchApp && !binding.sidebarContainer.isVisible) return
                val item = appAdapter?.getItemAt(position) ?: return

                val sectionLetter = appSection(item) ?: return

                // Skip redundant updates
                if (sectionLetter == lastSectionLetter) return
                lastSectionLetter = sectionLetter

                binding.azSidebar.setSelectedLetter(sectionLetter)
            }

            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                super.onScrollStateChanged(recyclerView, newState)
                appAdapter?.closeOpenedMenu()
                // Dragging the launch list should never hide/show the keyboard or close the drawer.
                if (flag == AppDrawerFlag.LaunchApp) return
                when (newState) {
                    RecyclerView.SCROLL_STATE_DRAGGING -> {
                        onTop = drawerSearchBar.isAtListStart(recyclerView)
                        if (onTop) {
                            if (requireContext().hasSoftKeyboard()) {
                                binding.search.hideKeyboard()
                            }
                        }
                        if (onTop && drawerSearchBar.isAtListEnd(recyclerView)) {
                            findNavController().popBackStack()
                        }
                    }

                    RecyclerView.SCROLL_STATE_IDLE -> {
                        if (drawerSearchBar.isAtListEnd(recyclerView)) {
                            binding.search.hideKeyboard()
                        } else if (drawerSearchBar.isAtListStart(recyclerView)) {
                            if (onTop) {
                                findNavController().popBackStack()
                            } else {
                                if (requireContext().hasSoftKeyboard()) {
                                    binding.search.showKeyboard()
                                }
                            }
                        }
                    }
                }
            }
        })

        binding.contactsRecyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            var onTop = false

            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                val layoutManager = recyclerView.layoutManager as? LinearLayoutManager ?: return
                val itemCount = layoutManager.itemCount
                if (itemCount == 0) return

                val firstVisible = layoutManager.findFirstVisibleItemPosition()
                val lastVisible = layoutManager.findLastVisibleItemPosition()
                if (firstVisible == RecyclerView.NO_POSITION || lastVisible == RecyclerView.NO_POSITION) return

                val position = when {
                    firstVisible <= 1 -> firstVisible
                    lastVisible >= itemCount - 2 -> lastVisible
                    else -> (firstVisible + lastVisible) / 2
                }.coerceIn(0, itemCount - 1)

                val item = contactAdapter?.getItemAt(position) ?: return

                val sectionLetter = item.displayName.firstOrNull()?.uppercaseChar()?.toString() ?: return

                // Skip redundant updates
                if (sectionLetter == lastSectionLetter) return
                lastSectionLetter = sectionLetter

                binding.azSidebar.setSelectedLetter(sectionLetter)
            }

            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                super.onScrollStateChanged(recyclerView, newState)
                when (newState) {

                    RecyclerView.SCROLL_STATE_DRAGGING -> {
                        onTop = drawerSearchBar.isAtListStart(recyclerView)
                        if (onTop) {
                            if (requireContext().hasSoftKeyboard()) {
                                binding.search.hideKeyboard()
                            }
                        }
                        if (onTop && drawerSearchBar.isAtListEnd(recyclerView)) {
                            findNavController().popBackStack()
                        }
                    }

                    RecyclerView.SCROLL_STATE_IDLE -> {
                        if (drawerSearchBar.isAtListEnd(recyclerView)) {
                            binding.search.hideKeyboard()
                        } else if (drawerSearchBar.isAtListStart(recyclerView)) {
                            if (onTop) {
                                findNavController().popBackStack()
                            } else {
                                if (requireContext().hasSoftKeyboard()) {
                                    binding.search.showKeyboard()
                                }
                            }
                        }
                    }
                }
            }
        })

        if (prefs.hideSearchView) {
            binding.search.isVisible = false
        } else {
            val appListButtonFlags = prefs.getMenuFlags("APPLIST_BUTTON_FLAGS", "00")
            when (flag) {
                AppDrawerFlag.LaunchApp -> {
                    setupProfileButtons(appAdapter)

                    binding.internetSearch.apply {
                        isVisible = appListButtonFlags[0]
                        setOnClickListener {
                            val query = binding.search.query.toString().trim()
                            if (query.isEmpty()) return@setOnClickListener
                            requireContext().searchCustomSearchEngine(query, prefs)
                        }
                    }
                    drawerSearchBar.attachAiSearchButton { binding.search.query.toString() }
                    binding.searchSwitcher.apply {
                        if (hasContactsPermission(context)) {
                            when (profileType) {
                                "WORK", "PRIVATE" -> isVisible = false
                                else -> {
                                    isVisible = appListButtonFlags[1]
                                    setOnClickListener {
                                        switchMenus()
                                        binding.contactsRecyclerView.post {
                                            appsAdapter.closeOpenedMenu()
                                        }
                                    }
                                }

                            }
                        } else {
                            binding.menuView.displayedChild = 0
                        }
                    }
                }

                AppDrawerFlag.HiddenApps -> {
                    binding.search.queryHint = getLocalizedString(R.string.hidden_apps)
                }

                AppDrawerFlag.SetHomeApp -> {
                    binding.search.queryHint = getLocalizedString(R.string.please_select_app)
                }

                else -> {}
            }
        }

        if (flag != AppDrawerFlag.LaunchApp) {
            binding.listEmptyHint.text = applyTextColor(getLocalizedString(R.string.drawer_list_empty_hint), prefs.appColor)
        }

        binding.search.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(query: String?): Boolean {
                val searchQuery = query?.trim()

                if (!searchQuery.isNullOrEmpty()) {

                    // Hashtag shortcut
                    if (searchQuery.startsWith("#")) return true

                    when (binding.menuView.displayedChild) {
                        0 -> { // appsAdapter
                            val firstItem = appAdapter?.getFirstInList()
                            val hasMatch = firstItem != null
                            if (hasMatch && (firstItem.equals(searchQuery, ignoreCase = true) || prefs.openAppOnEnter)) {
                                appAdapter?.launchFirstInList()
                            } else if (flag == AppDrawerFlag.LaunchApp) {
                                // No app to launch: hand the query over to the configured search engine
                                requireContext().searchCustomSearchEngine(searchQuery, prefs)
                            } else {
                                requireContext().searchOnPlayStore(searchQuery)
                            }
                        }

                        1 -> { // contactsAdapter
                            val firstItem = contactAdapter?.getFirstInList()
                            if (firstItem.equals(searchQuery, ignoreCase = true) || prefs.openAppOnEnter) {
                                contactAdapter?.launchFirstInList()
                            } else {
                                requireContext().searchOnPlayStore(searchQuery)
                            }
                        }
                    }

                    return true
                }

                return true
            }

            override fun onQueryTextChange(newText: String?): Boolean {
                if (flag == AppDrawerFlag.SetHomeApp) {
                    binding.clearHomeButton.apply {
                        isVisible = newText.isNullOrEmpty()
                    }
                }

                newText?.let {
                    when (binding.menuView.displayedChild) {
                        0 -> {
                            appAdapter?.filterApps(it.trim())
                            if (flag == AppDrawerFlag.LaunchApp) {
                                updateDrawerSidebar(appAdapter?.appsList.orEmpty())
                            }
                        }
                        1 -> contactAdapter?.filter?.filter(it.trim())
                    }
                }
                return false
            }
        })
    }

    private fun updateProfileUI(profileType: String) {
        val profiles = drawerSnapshot.orEmpty()
        val isWorkProfileAvailable = !profiles["WORK"].isNullOrEmpty() && profileType != "WORK"
        val isPrivateProfileAvailable = !profiles["PRIVATE"].isNullOrEmpty() &&
                profileType != "PRIVATE" &&
                !PrivateSpaceManager(requireContext()).isPrivateSpaceLocked() &&
                ismlauncherDefault(requireContext())
        val isSystemProfileAvailable = !profiles["SYSTEM"].isNullOrEmpty() && profileType != "SYSTEM"

        binding.workApps.isVisible = isWorkProfileAvailable
        binding.privateApps.isVisible = isPrivateProfileAvailable
        binding.systemApps.isVisible = isSystemProfileAvailable

        binding.search.queryHint = when (profileType) {
            "WORK" -> getLocalizedString(R.string.show_work_apps)
            "PRIVATE" -> getLocalizedString(R.string.show_private_apps)
            else -> getLocalizedString(R.string.show_apps)
        }
    }

    private fun setupProfileButtons(appAdapter: AppDrawerAdapter?) {
        fun onProfileClicked(newType: String) {
            drawerProfile = newType
            binding.menuView.displayedChild = 0
            setAppViewDetails(clearSearch = false)
            updateProfileUI(newType)
            if (appAdapter != null) {
                appAdapter.closeOpenedMenu()
                binding.appsRecyclerView.stopScroll()
                showDrawerSnapshot(appAdapter)
                binding.appsRecyclerView.scrollToPosition(0)
            }
        }

        // Initial setup
        updateProfileUI(drawerProfile)

        // Button listeners
        binding.workApps.setOnClickListener {
            onProfileClicked("WORK")
        }
        binding.privateApps.setOnClickListener {
            onProfileClicked("PRIVATE")
        }
        binding.systemApps.setOnClickListener {
            onProfileClicked("SYSTEM")
        }
    }


    fun switchMenus() {
        binding.apply {
            menuView.showNext()
            when (menuView.displayedChild) {
                0 -> {
                    setAppViewDetails()
                    updateProfileUI(drawerProfile)
                    showDrawerSnapshot(appsAdapter)
                }

                1 -> {
                    setContactViewDetails()
                    binding.sidebarContainer.isVisible = prefs.showAZSidebar
                    updateAZSidebarForContacts(contactsAdapter.contactsList)
                }
            }
        }
    }


    private fun setAppViewDetails(clearSearch: Boolean = true) {
        binding.apply {
            searchSwitcher.setImageResource(R.drawable.ic_contacts)
            search.queryHint = getLocalizedString(R.string.show_apps)
            if (clearSearch) search.setQuery("", false)
        }
    }

    private fun setContactViewDetails() {
        binding.apply {
            searchSwitcher.setImageResource(R.drawable.ic_apps)
            search.queryHint = getLocalizedString(R.string.show_contacts)
            search.setQuery("", false)
        }
    }

    private fun applyTextColor(text: String, color: Int): SpannableString {
        val spannableString = SpannableString(text)
        spannableString.setSpan(
            ForegroundColorSpan(color),
            0,
            text.length,
            Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        return spannableString
    }

    private fun convertKeyCodeToLetter(keyCode: Int): Char {
        return when (keyCode) {
            KeyEvent.KEYCODE_A -> 'A'
            KeyEvent.KEYCODE_B -> 'B'
            KeyEvent.KEYCODE_C -> 'C'
            KeyEvent.KEYCODE_D -> 'D'
            KeyEvent.KEYCODE_E -> 'E'
            KeyEvent.KEYCODE_F -> 'F'
            KeyEvent.KEYCODE_G -> 'G'
            KeyEvent.KEYCODE_H -> 'H'
            KeyEvent.KEYCODE_I -> 'I'
            KeyEvent.KEYCODE_J -> 'J'
            KeyEvent.KEYCODE_K -> 'K'
            KeyEvent.KEYCODE_L -> 'L'
            KeyEvent.KEYCODE_M -> 'M'
            KeyEvent.KEYCODE_N -> 'N'
            KeyEvent.KEYCODE_O -> 'O'
            KeyEvent.KEYCODE_P -> 'P'
            KeyEvent.KEYCODE_Q -> 'Q'
            KeyEvent.KEYCODE_R -> 'R'
            KeyEvent.KEYCODE_S -> 'S'
            KeyEvent.KEYCODE_T -> 'T'
            KeyEvent.KEYCODE_U -> 'U'
            KeyEvent.KEYCODE_V -> 'V'
            KeyEvent.KEYCODE_W -> 'W'
            KeyEvent.KEYCODE_X -> 'X'
            KeyEvent.KEYCODE_Y -> 'Y'
            KeyEvent.KEYCODE_Z -> 'Z'
            else -> throw IllegalArgumentException("Invalid key code: $keyCode")
        }
    }

    private fun initViewModel(
        flag: AppDrawerFlag,
        viewModel: MainViewModel,
        appAdapter: AppDrawerAdapter,
        contactAdapter: ContactDrawerAdapter
    ) {
        fun <T> observeList(
            liveData: LiveData<List<T>?>,
            currentList: List<T>,
            onPopulate: (List<T>) -> Unit,
            skipCondition: () -> Boolean = { false }
        ) {
            liveData.observe(viewLifecycleOwner) { newList ->
                if (skipCondition() || newList == currentList) return@observe
                newList?.let {
                    binding.listEmptyHint.isVisible = it.isEmpty()
                    binding.sidebarContainer.isVisible = prefs.showAZSidebar
                    onPopulate(it)
                }
            }
        }

        // 🔹 Observe hidden apps
        observeList(
            viewModel.hiddenApps, appAdapter.appsList,
            onPopulate = { populateAppList(it, appAdapter) },
            skipCondition = { flag != AppDrawerFlag.HiddenApps }
        )

        // 🔹 Observe contacts
        observeList(
            viewModel.contactList, contactAdapter.contactsList,
            onPopulate = { populateContactList(it, contactAdapter) },
            skipCondition = { binding.menuView.displayedChild != 0 }
        )

        if (flag == AppDrawerFlag.LaunchApp) {
            val history = DrawerLaunchHistory(requireContext())
            fun snapshotOf(apps: List<AppListItem>) = apps.groupBy { it.profileType }.mapValues { (_, profileApps) ->
                if (useUsageOrder) history.order(profileApps) else profileApps
            }

            // Open on the list loaded in the background (ranked with current launch counts), and
            // only fall back to a loading hint when there is none yet.
            val cached = viewModel.cachedDrawerApps
            if (cached != null) {
                drawerSnapshot = snapshotOf(cached)
                if (!prefs.hideSearchView) updateProfileUI(drawerProfile)
            }
            showDrawerSnapshot(appAdapter)

            viewLifecycleOwner.lifecycleScope.launch {
                val fresh = try {
                    viewModel.refreshDrawerApps().await()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                when {
                    fresh == null && cached != null -> return@launch
                    fresh == null -> drawerLoadFailed = true
                    // The order stays fixed for this visit unless apps were installed, removed,
                    // hidden or pinned since the cached list was loaded.
                    cached != null && fresh.toSet() == cached.toSet() -> return@launch
                    else -> drawerSnapshot = snapshotOf(fresh)
                }
                if (!prefs.hideSearchView) updateProfileUI(drawerProfile)
                if (binding.menuView.displayedChild == 0) showDrawerSnapshot(appAdapter)
            }
            return
        }

        viewModel.appList.observe(viewLifecycleOwner) { rawAppList ->
            if (flag == AppDrawerFlag.HiddenApps || rawAppList == null) return@observe
            val profileCounts = rawAppList.groupingBy { it.profileType }.eachCount()
            for (profile in listOf("SYSTEM", "WORK", "PRIVATE", "USER")) {
                prefs.setProfileCounter(profile, profileCounts[profile] ?: 0)
            }
            if (binding.menuView.displayedChild == 0) showProfileApps(rawAppList, appAdapter)
        }
    }

    private fun showProfileApps(rawApps: List<AppListItem>, appAdapter: AppDrawerAdapter) {
        val apps = rawApps.filter { it.profileType.equals(drawerProfile, ignoreCase = true) }
        binding.listEmptyHint.isVisible = apps.isEmpty()
        binding.sidebarContainer.isVisible = prefs.showAZSidebar
        if (apps != appAdapter.appsList) populateAppList(apps, appAdapter)
    }

    private fun showDrawerSnapshot(appAdapter: AppDrawerAdapter) {
        val snapshot = drawerSnapshot
        val apps = snapshot?.get(drawerProfile).orEmpty()
        val hint = when {
            drawerLoadFailed -> R.string.drawer_load_failed
            snapshot == null -> R.string.drawer_loading_apps
            else -> R.string.drawer_list_empty_hint
        }
        binding.listEmptyHint.text = applyTextColor(getLocalizedString(hint), prefs.appColor)
        binding.listEmptyHint.isVisible = apps.isEmpty()
        if (apps != appAdapter.appsList) populateAppList(apps, appAdapter)
        updateDrawerSidebar(apps)
    }

    private fun updateDrawerSidebar(apps: List<AppListItem>) {
        binding.sidebarContainer.isVisible = prefs.showAZSidebar && !useUsageOrder &&
            apps.isNotEmpty() && binding.search.query.isBlank()
        if (binding.sidebarContainer.isVisible) {
            binding.azSidebar.setAvailableLetters(apps.mapNotNull(::appSection).toSet())
        }
    }

    private fun appSection(item: AppListItem): String? {
        if (item.category == AppCategory.PINNED) return "★"
        val label = prefs.getAppAlias(item.activityPackage).ifBlank { item.activityLabel }
        return ChineseSortHelper.sectionKey(label, prefs.appLanguage)
            ?: label.firstOrNull()?.uppercaseChar()?.toString()
    }

    override fun onResume() {
        super.onResume()
        if (requireContext().hasSoftKeyboard()) {
            binding.search.showKeyboard()
        }
    }

    override fun onStop() {
        super.onStop()
        if (requireContext().hasSoftKeyboard()) {
            binding.search.hideKeyboard()
        }
    }


    private fun View.showKeyboard() {
        val prefs = Prefs(requireContext())
        if (!prefs.autoShowKeyboard) return
        if (prefs.hideSearchView) return

        val searchTextView = binding.search.findViewById<TextView>(R.id.search_src_text)
        searchTextView.requestFocus()

        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        searchTextView.postDelayed({
            searchTextView.requestFocus()
            imm.showSoftInput(searchTextView, 0)
        }, 100)
    }

    private fun View.hideKeyboard() {
        val imm: InputMethodManager? =
            context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager?
        imm?.hideSoftInputFromWindow(windowToken, 0)
        this.clearFocus()
    }


    private fun populateAppList(apps: List<AppListItem>, appAdapter: AppDrawerAdapter) {
        // Render directly into the drawer; translating each row as the keyboard appears
        // looks like a quick scroll, especially when a fresh list follows a cached one.
        appAdapter.setAppList(apps.toMutableList(), binding.search.query.toString().trim())

        // ✅ ENABLE dynamic AZ letters
        updateAZSidebarForApps(apps)
    }

    private fun populateContactList(contacts: List<ContactListItem>, contactAdapter: ContactDrawerAdapter) {
        val animation =
            AnimationUtils.loadLayoutAnimation(requireContext(), R.anim.layout_anim_from_bottom)
        binding.contactsRecyclerView.layoutAnimation = animation
        contactAdapter.setContactList(contacts.toMutableList())

        // ✅ ENABLE dynamic AZ letters
        updateAZSidebarForContacts(contacts)
    }

    private fun appClickListener(
        viewModel: MainViewModel,
        flag: AppDrawerFlag,
        n: Int = 0
    ): (appListItem: AppListItem) -> Unit = { appModel ->
        viewModel.selectedApp(this, appModel, flag, n)
        if (flag == AppDrawerFlag.LaunchApp || flag == AppDrawerFlag.HiddenApps)
            findNavController().popBackStack(R.id.mainFragment, false)
        else
            findNavController().popBackStack()
    }

    private fun appDeleteListener(): (appListItem: AppListItem) -> Unit = { appModel ->
        if (requireContext().isSystemApp(appModel.activityPackage))
            showShortToast(getLocalizedString(R.string.can_not_delete_system_apps))
        else {
            val appPackage = appModel.activityPackage
            val intent = Intent(Intent.ACTION_DELETE)
            intent.data = "package:$appPackage".toUri()
            requireContext().startActivity(intent)
        }

    }

    private fun appRenameListener(): (appPackage: String, appAlias: String) -> Unit = { appPackage, appAlias ->
        val prefs = Prefs(requireContext())
        prefs.setAppAlias(appPackage, appAlias)
        findNavController().popBackStack()
    }

    private fun appTagListener(): (appPackage: String, appTag: String, appUser: UserHandle) -> Unit = { appPackage, appTag, appUser ->
        val prefs = Prefs(requireContext())
        prefs.setAppTag(appPackage, appTag, appUser)
        findNavController().popBackStack()
    }

    private fun appShowHideListener(): (flag: AppDrawerFlag, appListItem: AppListItem) -> Unit = { flag, appModel ->
        val prefs = Prefs(requireContext())
        val newSet = mutableSetOf<String>()
        newSet.addAll(prefs.hiddenApps)

        if (flag == AppDrawerFlag.HiddenApps) {
            newSet.remove(appModel.activityPackage) // for backward compatibility
            newSet.remove(appModel.activityPackage + "|" + appModel.user.hashCode()) // for backward compatibility
            newSet.remove(appModel.activityPackage + "|" + appModel.activityClass + "|" + appModel.user.hashCode())
        } else {
            newSet.add(appModel.activityPackage + "|" + appModel.activityClass + "|" + appModel.user.hashCode())
        }

        prefs.hiddenApps = newSet
        if (flag == AppDrawerFlag.LaunchApp) {
            drawerSnapshot = drawerSnapshot?.mapValues { (_, apps) -> apps.filterNot { it == appModel } }
            updateDrawerSidebar(appsAdapter.appsList)
        }

        if (newSet.isEmpty()) findNavController().popBackStack()
    }

    private fun appInfoListener(): (appListItem: AppListItem) -> Unit = { appModel ->
        openAppInfo(
            requireContext(),
            appModel.user,
            appModel.activityPackage
        )
        findNavController().popBackStack(R.id.mainFragment, false)
    }

    // Handles click on a contact item
    private fun contactClickListener(
        viewModel: MainViewModel,
        n: Int = 0
    ): (contactItem: ContactListItem) -> Unit = { contactModel ->
        viewModel.selectedContact(this, contactModel, n)
        // Close the drawer or fragment after selection
        findNavController().popBackStack()
    }

    private fun updateAZSidebarForApps(apps: List<AppListItem>) {
        val letters = mutableSetOf<String>()

        apps.forEach { item ->
            when (item.category) {
                AppCategory.PINNED -> letters.add("★")
                else -> {
                    val sectionLetter = ChineseSortHelper.sectionKey(item.activityLabel, prefs.appLanguage)
                        ?: item.activityLabel.firstOrNull()?.uppercaseChar()?.toString()
                    sectionLetter?.let { letters.add(it) }
                }
            }
        }

        binding.azSidebar.setAvailableLetters(letters)
    }

    private fun updateAZSidebarForContacts(contacts: List<ContactListItem>) {
        val letters = contacts.mapNotNull {
            it.displayName.firstOrNull()?.uppercaseChar()?.toString()
        }.toSet()

        binding.azSidebar.setAvailableLetters(letters)
    }

    private fun createClearApp(): AppListItem {
        val userManager = requireContext().getSystemService(Context.USER_SERVICE) as UserManager
        return AppListItem(
            activityLabel = "Clear",
            activityPackage = emptyString(),
            activityClass = emptyString(),
            user = userManager.userProfiles[0],
            profileType = "SYSTEM",
            customTag = emptyString(),
            category = AppCategory.REGULAR
        )
    }

    private fun setupClearHomeButton(position: Int) {
        val currentApp = prefs.getHomeAppModel(position)
        val hasCurrentApp =
            currentApp.activityPackage.isNotEmpty() && currentApp.activityClass.isNotEmpty()

        binding.clearHomeButton.apply {
            isVisible = hasCurrentApp
            if (hasCurrentApp) {
                text = getLocalizedString(R.string.clear_home_app)
                setTextColor(prefs.appColor)
                textSize = prefs.appSize.toFloat()
                setOnClickListener {
                    prefs.setHomeAppModel(position, createClearApp())
                    findNavController().popBackStack()
                }
            }
        }
    }
}