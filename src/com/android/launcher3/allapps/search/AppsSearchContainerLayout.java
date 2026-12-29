/*
 * Copyright (C) 2017 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.android.launcher3.allapps.search;

import static android.view.View.MeasureSpec.EXACTLY;
import static android.view.View.MeasureSpec.getSize;
import static android.view.View.MeasureSpec.makeMeasureSpec;

import static com.android.launcher3.icons.IconNormalizer.ICON_VISIBLE_AREA_FACTOR;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.icu.text.Collator;
import android.icu.text.RuleBasedCollator;
import android.os.Build;
import android.text.Selection;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.text.method.TextKeyListener;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewGroup.MarginLayoutParams;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.RelativeLayout;

import androidx.annotation.NonNull;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.RecyclerView;

import app.murinelauncher.widget.search.QsbCapsuleBackdropView;
import app.murinelauncher.widget.search.QsbCapsuleStyle;

import com.android.launcher3.DeviceProfile;
import com.android.launcher3.ExtendedEditText;
import com.android.launcher3.Insettable;
import com.android.launcher3.LauncherPrefChangeListener;
import com.android.launcher3.LauncherPrefs;
import com.android.launcher3.R;
import com.android.launcher3.allapps.ActivityAllAppsContainerView;
import com.android.launcher3.allapps.AllAppsRecyclerView;
import com.android.launcher3.allapps.AllAppsStore;
import com.android.launcher3.allapps.BaseAllAppsAdapter.AdapterItem;
import com.android.launcher3.allapps.PrivateProfileManager;
import com.android.launcher3.allapps.SearchUiManager;
import com.android.launcher3.model.data.AppInfo;
import com.android.launcher3.search.SearchCallback;
import com.android.launcher3.views.ActivityContext;

import java.util.ArrayList;

/**
 * Floating morphing capsule container for All-apps search.
 *
 * Separates the visual-effect background layer ({@link QsbCapsuleBackdropView}) from the crisp
 * foreground text/icon layer (which always uses {@code setRenderEffect(null)}).
 *
 * Morphs smoothly (inspired by Flow-Tube/Flow) between:
 * - A collapsed floating circle with search icon pinned to bottom-right (LTR, RTL-proof)
 *   when idle/not scrolling.
 * - A full-width floating search capsule whenever the app drawer is scrolled up or down,
 *   or when the user taps/focuses the search control.
 */
public class AppsSearchContainerLayout extends FrameLayout
        implements SearchUiManager, SearchCallback<AdapterItem>,
        AllAppsStore.OnUpdateListener, Insettable, AllAppsRecyclerView.CapsuleScrollListener {

    private static final long MORPH_DURATION_MS = 280L;
    private static final long IDLE_COLLAPSE_DELAY_MS = 1600L;
    private static final float CIRCLE_MARGIN_DP = 16f;
    private static final float EXTRA_BOTTOM_MARGIN_DP = 12f;

    private final ActivityContext mLauncher;
    private final AllAppsSearchBarController mSearchBarController;
    private final SpannableStringBuilder mSearchQueryBuilder;
    private final Collator mLabelMatcher;
    private final float mDensity;

    private ActivityAllAppsContainerView<?> mAppsView;
    private QsbCapsuleBackdropView mBackdropView;
    private ExtendedEditText mEditText;
    private ImageView mSearchIcon;
    private View mContentLayer;
    private AllAppsRecyclerView mObservedRecyclerView;

    private int mExpandedWidth = 0;
    private int mCapsuleHeight = 0;
    private int mNavBarBottomInset = 0;
    private int mImeBottomInset = 0;

    /** 0f = collapsed floating circle (bottom-right), 1f = expanded full-width capsule. */
    private float mMorphProgress = 0f;
    private boolean mIsExpanded = false;
    private ValueAnimator mMorphAnimator;

    private final Runnable mCollapseRunnable = () -> {
        if (!shouldStayExpanded()) {
            setExpanded(false, true);
        }
    };

    private final LauncherPrefChangeListener mPrefListener = key -> {
        if (LauncherPrefs.QSB_CAPSULE_STYLE.getSharedPrefKey().equals(key)
                || LauncherPrefs.QSB_ALPHA.getSharedPrefKey().equals(key)) {
            post(this::applyCapsuleStyle);
        }
    };

    public AppsSearchContainerLayout(Context context) {
        this(context, null);
    }

    public AppsSearchContainerLayout(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public AppsSearchContainerLayout(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        mDensity = context.getResources().getDisplayMetrics().density;
        mLauncher = ActivityContext.lookupContext(context);
        mSearchBarController = new AllAppsSearchBarController();

        mSearchQueryBuilder = new SpannableStringBuilder();
        Selection.setSelection(mSearchQueryBuilder, 0);

        mLabelMatcher = Collator.getInstance();
        mLabelMatcher.setStrength(Collator.PRIMARY);
        mLabelMatcher.setDecomposition(Collator.CANONICAL_DECOMPOSITION);
        if (mLabelMatcher instanceof RuleBasedCollator rba) {
            rba.setAlternateHandlingShifted(true);
        }

        // Enforce LTR so bottom-right pinning is never mirrored in Arabic (RTL).
        setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        setClipChildren(false);
        setClipToPadding(false);
        setElevation(10f * mDensity);
        setTranslationZ(6f * mDensity);
        mCapsuleHeight = getResources().getDimensionPixelSize(R.dimen.all_apps_search_bar_field_height);
    }

    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();
        mBackdropView = findViewById(R.id.all_apps_capsule_backdrop);
        mContentLayer = findViewById(R.id.all_apps_capsule_content);
        mEditText = findViewById(R.id.all_apps_search_edit_text);
        mSearchIcon = findViewById(R.id.all_apps_capsule_search_icon);

        ensureCrispForeground();

        // Tapping the collapsed circle expands the capsule and focuses search.
        setOnClickListener(v -> {
            if (!mIsExpanded) {
                setExpanded(true, true);
                if (mEditText != null) {
                    mEditText.postDelayed(() -> {
                        mEditText.requestFocus();
                        mEditText.showKeyboard();
                    }, 80);
                }
            }
        });

        if (mEditText != null) {
            mEditText.setOnFocusChangeListener((v, hasFocus) -> {
                if (hasFocus) {
                    removeCallbacks(mCollapseRunnable);
                    setExpanded(true, true);
                } else if (!shouldStayExpanded()) {
                    scheduleCollapse();
                }
            });
        }

        // Track navigation bar and IME insets for safe bottom-right floating placement.
        ViewCompat.setOnApplyWindowInsetsListener(this, (v, windowInsets) -> {
            Insets navBars = windowInsets.getInsets(WindowInsetsCompat.Type.navigationBars());
            Insets ime = windowInsets.getInsets(WindowInsetsCompat.Type.ime());
            mNavBarBottomInset = navBars.bottom;
            mImeBottomInset = ime.bottom;
            updateBottomRightMargins();
            return windowInsets;
        });

        applyCapsuleStyle();
        applyMorphVisuals(mMorphProgress);
    }

    /** Guarantees text and icon foreground layers never receive blur or distortion RenderEffects. */
    private void ensureCrispForeground() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (mContentLayer != null) mContentLayer.setRenderEffect(null);
            if (mEditText != null) mEditText.setRenderEffect(null);
            if (mSearchIcon != null) mSearchIcon.setRenderEffect(null);
        }
    }

    private void applyCapsuleStyle() {
        if (mBackdropView == null) return;
        QsbCapsuleStyle style = LauncherPrefs.QSB_CAPSULE_STYLE.get(getContext());
        float alpha = LauncherPrefs.QSB_ALPHA.get(getContext()) / 100f;
        mBackdropView.setStyle(style);
        mBackdropView.setSurfaceOpacity(alpha);
        ensureCrispForeground();
        refreshBackdropSource();
    }

    private void refreshBackdropSource() {
        if (mAppsView == null || mBackdropView == null) return;
        View rv = mAppsView.getActiveRecyclerView();
        if (rv instanceof AllAppsRecyclerView allAppsRv) {
            if (mObservedRecyclerView != allAppsRv) {
                if (mObservedRecyclerView != null) {
                    mObservedRecyclerView.setCapsuleScrollListener(null);
                }
                mObservedRecyclerView = allAppsRv;
                mObservedRecyclerView.setCapsuleScrollListener(this);
            }
            allAppsRv.setClipChildren(false);
            allAppsRv.setClipToPadding(false);
            // Disable clipping on immediate parent containers so icons flow behind capsule.
            ViewGroup p = (ViewGroup) allAppsRv.getParent();
            while (p != null && p != mAppsView) {
                p.setClipChildren(false);
                p.setClipToPadding(false);
                if (p.getParent() instanceof ViewGroup parentGroup) {
                    p = parentGroup;
                } else {
                    break;
                }
            }
        }
        mBackdropView.setBackdropSource(rv);
    }

    private boolean shouldStayExpanded() {
        if (mEditText == null) return false;
        return mEditText.hasFocus() || !TextUtils.isEmpty(mEditText.getText());
    }

    private void scheduleCollapse() {
        removeCallbacks(mCollapseRunnable);
        postDelayed(mCollapseRunnable, IDLE_COLLAPSE_DELAY_MS);
    }

    private void setExpanded(boolean expanded, boolean animate) {
        if (mIsExpanded == expanded && (mMorphAnimator == null || !mMorphAnimator.isRunning())) {
            return;
        }
        mIsExpanded = expanded;
        float target = expanded ? 1f : 0f;

        if (mMorphAnimator != null) {
            mMorphAnimator.cancel();
        }
        if (!animate) {
            mMorphProgress = target;
            applyMorphVisuals(target);
            requestLayout();
            return;
        }

        mMorphAnimator = ValueAnimator.ofFloat(mMorphProgress, target);
        mMorphAnimator.setDuration(MORPH_DURATION_MS);
        mMorphAnimator.setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f));
        mMorphAnimator.addUpdateListener(anim -> {
            mMorphProgress = (float) anim.getAnimatedValue();
            applyMorphVisuals(mMorphProgress);
            requestLayout();
            if (mBackdropView != null) {
                mBackdropView.invalidate();
            }
        });
        mMorphAnimator.start();
    }

    private void applyMorphVisuals(float progress) {
        if (mBackdropView != null) {
            mBackdropView.setCornerRadiusPx(mCapsuleHeight * 0.5f);
        }
        if (mEditText != null) {
            float textAlpha = Math.max(0f, (progress - 0.35f) / 0.65f);
            mEditText.setAlpha(textAlpha);
            boolean interactive = progress > 0.6f;
            mEditText.setEnabled(interactive);
            mEditText.setClickable(interactive);
            mEditText.setVisibility(progress <= 0.02f ? View.INVISIBLE : View.VISIBLE);
        }
        if (mSearchIcon != null) {
            // Center the search icon inside the collapsed circle, then smoothly slide left as capsule expands.
            int currentW = computeCurrentWidth(progress);
            float collapsedCenterMargin = Math.max(0f, (currentW - mSearchIcon.getWidth()) * 0.5f);
            float expandedStartMargin = 16f * mDensity;
            float targetMargin = lerp(collapsedCenterMargin, expandedStartMargin, progress);
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) mSearchIcon.getLayoutParams();
            if (lp != null) {
                lp.gravity = Gravity.CENTER_VERTICAL | Gravity.LEFT;
                lp.leftMargin = Math.round(targetMargin);
                lp.setMarginStart(Math.round(targetMargin));
                mSearchIcon.setLayoutParams(lp);
            }
            mSearchIcon.setAlpha(1f);
        }
        ensureCrispForeground();
    }

    private int computeCurrentWidth(float progress) {
        int circleSize = Math.max(mCapsuleHeight, (int) (48f * mDensity));
        int expandedW = mExpandedWidth > 0 ? mExpandedWidth : circleSize;
        return Math.round(lerp(circleSize, expandedW, progress));
    }

    private static float lerp(float start, float end, float fraction) {
        return start + (end - start) * fraction;
    }

    private void updateBottomRightMargins() {
        ViewGroup.LayoutParams rawLp = getLayoutParams();
        if (!(rawLp instanceof MarginLayoutParams lp)) return;

        int rightMargin = Math.round(CIRCLE_MARGIN_DP * mDensity);
        int bottomMargin = Math.max(mNavBarBottomInset, mImeBottomInset)
                + Math.round(EXTRA_BOTTOM_MARGIN_DP * mDensity);

        lp.rightMargin = rightMargin;
        lp.leftMargin = 0;
        lp.bottomMargin = bottomMargin;

        if (rawLp instanceof RelativeLayout.LayoutParams rlp) {
            rlp.removeRule(RelativeLayout.ALIGN_PARENT_TOP);
            rlp.removeRule(RelativeLayout.ALIGN_PARENT_LEFT);
            rlp.removeRule(RelativeLayout.ALIGN_PARENT_START);
            rlp.removeRule(RelativeLayout.ALIGN_PARENT_END);
            rlp.removeRule(RelativeLayout.CENTER_HORIZONTAL);
            rlp.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
            rlp.addRule(RelativeLayout.ALIGN_PARENT_RIGHT);
        } else if (rawLp instanceof FrameLayout.LayoutParams flp) {
            flp.gravity = Gravity.BOTTOM | Gravity.RIGHT;
        }
        setLayoutParams(lp);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (mAppsView != null) {
            mAppsView.getAppsStore().addUpdateListener(this);
        }
        LauncherPrefs.get(getContext()).addListener(
                mPrefListener,
                LauncherPrefs.QSB_CAPSULE_STYLE,
                LauncherPrefs.QSB_ALPHA
        );
        updateBottomRightMargins();
        refreshBackdropSource();
        applyCapsuleStyle();
        // Start collapsed to bottom-right circle when idle.
        if (!shouldStayExpanded()) {
            setExpanded(false, false);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        removeCallbacks(mCollapseRunnable);
        if (mMorphAnimator != null) {
            mMorphAnimator.cancel();
        }
        if (mObservedRecyclerView != null) {
            mObservedRecyclerView.setCapsuleScrollListener(null);
            mObservedRecyclerView = null;
        }
        if (mAppsView != null) {
            mAppsView.getAppsStore().removeUpdateListener(this);
        }
        LauncherPrefs.get(getContext()).removeListener(
                mPrefListener,
                LauncherPrefs.QSB_CAPSULE_STYLE,
                LauncherPrefs.QSB_ALPHA
        );
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        DeviceProfile dp = mLauncher.getDeviceProfile();
        View parent = getParent() instanceof View ? (View) getParent() : null;
        int parentW = parent != null && parent.getWidth() > 0 ? parent.getWidth() : getSize(widthMeasureSpec);

        int horizontalMargin = Math.round(CIRCLE_MARGIN_DP * mDensity) * 2;
        int maxExpanded = Math.max(mCapsuleHeight, parentW - horizontalMargin);

        if (mAppsView != null && mAppsView.getActiveRecyclerView() != null) {
            int rowWidth = parentW - mAppsView.getActiveRecyclerView().getPaddingLeft()
                    - mAppsView.getActiveRecyclerView().getPaddingRight();
            int cellWidth = DeviceProfile.calculateCellWidth(rowWidth,
                    dp.cellLayoutBorderSpacePx.x, dp.numShownHotseatIcons);
            int iconVisibleSize = Math.round(ICON_VISIBLE_AREA_FACTOR * dp.iconSizePx);
            int iconPadding = cellWidth - iconVisibleSize;
            int preferredWidth = rowWidth - iconPadding;
            if (preferredWidth > mCapsuleHeight) {
                mExpandedWidth = Math.min(preferredWidth, maxExpanded);
            } else {
                mExpandedWidth = maxExpanded;
            }
        } else {
            mExpandedWidth = maxExpanded;
        }

        int currentWidth = computeCurrentWidth(mMorphProgress);
        int h = mCapsuleHeight > 0 ? mCapsuleHeight : getSize(heightMeasureSpec);
        super.onMeasure(makeMeasureSpec(currentWidth, EXACTLY), makeMeasureSpec(h, EXACTLY));
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        View parent = getParent() instanceof View ? (View) getParent() : null;
        if (parent != null) {
            // Guarantee fixed bottom-right alignment even if parent is RTL.
            int rightMargin = Math.round(CIRCLE_MARGIN_DP * mDensity);
            int expectedRight = parent.getWidth() - rightMargin;
            int expandedShift = (mExpandedWidth - (right - left)) * 0;
            int targetLeft = expectedRight - (right - left) - expandedShift;
            setTranslationX(targetLeft - left);
        }
        applyMorphVisuals(mMorphProgress);
        if (mBackdropView != null) {
            mBackdropView.invalidate();
        }
    }

    @Override
    public void onCapsuleScrolled(int dy) {
        if (mBackdropView != null) {
            mBackdropView.invalidate();
        }
        if (Math.abs(dy) > 0) {
            removeCallbacks(mCollapseRunnable);
            setExpanded(true, true);
        }
    }

    @Override
    public void onCapsuleScrollStateChanged(int newState) {
        if (mBackdropView != null) {
            mBackdropView.invalidate();
        }
        if (newState == RecyclerView.SCROLL_STATE_DRAGGING
                || newState == RecyclerView.SCROLL_STATE_SETTLING) {
            removeCallbacks(mCollapseRunnable);
            setExpanded(true, true);
        } else if (newState == RecyclerView.SCROLL_STATE_IDLE) {
            if (!shouldStayExpanded()) {
                scheduleCollapse();
            }
        }
    }

    @Override
    public void initializeSearch(ActivityAllAppsContainerView<?> appsView) {
        mAppsView = appsView;
        if (mEditText != null) {
            mSearchBarController.initialize(
                    new DefaultAppSearchAlgorithm(getContext(), true),
                    mEditText, mLauncher, this);
        }
        refreshBackdropSource();
    }

    @Override
    public void onAppsUpdated() {
        mSearchBarController.refreshSearchResult();
        refreshBackdropSource();
    }

    @Override
    public void resetSearch() {
        mSearchBarController.reset();
        if (!shouldStayExpanded()) {
            setExpanded(false, true);
        }
    }

    @Override
    public void preDispatchKeyEvent(KeyEvent event) {
        if (mEditText == null) return;
        if (!mSearchBarController.isSearchFieldFocused()
                && event.getAction() == KeyEvent.ACTION_DOWN) {
            final int unicodeChar = event.getUnicodeChar();
            final boolean isKeyNotWhitespace = unicodeChar > 0
                    && !Character.isWhitespace(unicodeChar) && !Character.isSpaceChar(unicodeChar);
            if (isKeyNotWhitespace) {
                boolean gotKey = TextKeyListener.getInstance().onKeyDown(mEditText, mSearchQueryBuilder,
                        event.getKeyCode(), event);
                if (gotKey && mSearchQueryBuilder.length() > 0) {
                    setExpanded(true, true);
                    mSearchBarController.focusSearchField();
                }
            }
        }
    }

    @Override
    public void onSearchResult(String query, ArrayList<AdapterItem> items) {
        if (items != null) {
            PrivateProfileManager ppm = mAppsView.getPrivateProfileManager();
            String privateSpaceLabel = getContext().getString(R.string.private_space_label);
            if (ppm != null && ppm.isPrivateSpaceHidden() && (
                    mLabelMatcher.compare(query, privateSpaceLabel) == 0
                            || mLabelMatcher.compare(query, "private space") == 0)) {
                AppInfo unlockInfo = new AppInfo();
                unlockInfo.title = privateSpaceLabel;
                unlockInfo.bitmap = ppm.preparePSUnlockBitmapInfo();
                unlockInfo.intent = new Intent(PrivateProfileManager.ACTION_PRIVATE_SPACE_UNLOCK);
                unlockInfo.contentDescription = privateSpaceLabel;
                items.add(0, AdapterItem.asApp(unlockInfo));
            }
            mAppsView.setSearchResults(items);
        }
    }

    @Override
    public void clearSearchResult() {
        mSearchQueryBuilder.clear();
        mSearchQueryBuilder.clearSpans();
        Selection.setSelection(mSearchQueryBuilder, 0);
        mAppsView.onClearSearchResult();
        if (!shouldStayExpanded()) {
            scheduleCollapse();
        }
    }

    @Override
    public void setInsets(@NonNull Rect insets) {
        mNavBarBottomInset = Math.max(mNavBarBottomInset, insets.bottom);
        updateBottomRightMargins();
        refreshBackdropSource();
    }

    @Override
    public ExtendedEditText getEditText() {
        return mEditText;
    }
}
