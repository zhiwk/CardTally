package com.example.cardtally

import androidx.appcompat.app.AlertDialog
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.cardtally.adapter.AssetAdapter
import com.example.cardtally.database.DatabaseHelper
import com.example.cardtally.util.ArchivedAssetActions
import com.example.cardtally.model.Asset
import com.google.android.material.bottomnavigation.BottomNavigationView

class ArchivedAssetsFragment : Fragment() {
    private lateinit var sectionsContainer: LinearLayout
    private lateinit var textEmpty: TextView
    private lateinit var toggleAmounts: android.widget.ImageButton
    private lateinit var databaseHelper: DatabaseHelper
    private var deleteDialog: AlertDialog? = null
    private var amountsVisible = true

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        val view = inflater.inflate(R.layout.fragment_archived_assets, container, false)

        sectionsContainer = view.findViewById(R.id.archived_sections)
        textEmpty = view.findViewById(R.id.text_empty)
        toggleAmounts = view.findViewById(R.id.btn_toggle_archived_amount_visibility)
        amountsVisible = requireContext().getSharedPreferences(ASSET_PREFERENCES, 0)
            .getBoolean(ASSET_AMOUNTS_VISIBLE, true)
        updateAmountToggle()
        toggleAmounts.setOnClickListener {
            amountsVisible = !amountsVisible
            requireContext().getSharedPreferences(ASSET_PREFERENCES, 0)
                .edit().putBoolean(ASSET_AMOUNTS_VISIBLE, amountsVisible).apply()
            updateAmountToggle()
            loadAssets()
        }
        view.findViewById<View>(R.id.btn_back).setOnClickListener {
            parentFragmentManager.popBackStack()
        }

        databaseHelper = DatabaseHelper(requireContext())

        loadAssets()

        return view
    }

    override fun onResume() {
        super.onResume()
        amountsVisible = requireContext().getSharedPreferences(ASSET_PREFERENCES, 0)
            .getBoolean(ASSET_AMOUNTS_VISIBLE, true)
        updateAmountToggle()
        loadAssets()
        hideBottomNav()
    }

    override fun onPause() {
        super.onPause()
        showBottomNav()
    }

    override fun onDestroyView() {
        deleteDialog?.dismiss()
        deleteDialog = null
        super.onDestroyView()
    }

    private fun loadAssets() {
        val assets = databaseHelper.getArchivedAssets()
        if (assets.isEmpty()) {
            textEmpty.visibility = View.VISIBLE
            sectionsContainer.visibility = View.GONE
            sectionsContainer.removeAllViews()
        } else {
            textEmpty.visibility = View.GONE
            sectionsContainer.visibility = View.VISIBLE
            renderAssets(assets)
        }
    }

    private fun renderAssets(assets: List<Asset>) {
        sectionsContainer.removeAllViews()
        val recycler = RecyclerView(requireContext()).apply {
            layoutManager = LinearLayoutManager(requireContext())
            isNestedScrollingEnabled = false
            adapter = createAdapter(assets)
        }
        sectionsContainer.addView(recycler)
    }

    private fun createAdapter(assets: List<Asset>): AssetAdapter {
        return AssetAdapter(assets, object : AssetAdapter.OnAssetActionListener {
            override fun onClick(asset: Asset) {
                parentFragmentManager.beginTransaction()
                    .replace(R.id.fragment_container, AssetRecordsFragment.newInstance(
                        asset.name, asset.amount, asset.type, asset.id, asset.categoryLabel
                    ))
                    .addToBackStack(null)
                    .commit()
            }
            override fun onEdit(asset: Asset) = Unit

            override fun onDelete(asset: Asset) {
                deleteDialog = AssetDeletionImpactDialog.show(
                    requireContext(), databaseHelper, asset.id, asset.name, ::loadAssets
                )
            }

            override fun onArchive(asset: Asset) {
                ArchivedAssetActions.restore(requireContext(), databaseHelper, asset.id, ::loadAssets)
            }
            override fun onMore(asset: Asset) {
                android.widget.PopupMenu(requireContext(), sectionsContainer).apply {
                    menu.add(getString(R.string.asset_unarchive_content_description)).setOnMenuItemClickListener {
                        ArchivedAssetActions.restore(requireContext(), databaseHelper, asset.id, ::loadAssets)
                        true
                    }
                    menu.add(getString(R.string.asset_delete_content_description)).setOnMenuItemClickListener {
                        deleteDialog = AssetDeletionImpactDialog.show(
                            requireContext(), databaseHelper, asset.id, asset.name, ::loadAssets
                        )
                        true
                    }
                    show()
                }
            }
        }, archivedMode = true, showAmount = true, canManageArchivedAsset = { databaseHelper.canManageAsset(it.id) })
            .also { it.setAmountsVisible(amountsVisible) }
    }

    private fun updateAmountToggle() {
        toggleAmounts.setImageResource(if (amountsVisible) R.drawable.tabler_eye else R.drawable.tabler_eye_off)
        toggleAmounts.contentDescription = getString(
            if (amountsVisible) R.string.asset_page_hide_amounts else R.string.asset_page_show_amounts
        )
    }

    companion object {
        private const val ASSET_PREFERENCES = "asset_page_preferences"
        private const val ASSET_AMOUNTS_VISIBLE = "asset_amounts_visible"
    }

    private fun hideBottomNav() {
        val bottomNav = requireActivity().findViewById<BottomNavigationView>(R.id.bottom_navigation)
        bottomNav?.visibility = View.GONE
    }

    private fun showBottomNav() {
        val bottomNav = requireActivity().findViewById<BottomNavigationView>(R.id.bottom_navigation)
        bottomNav?.visibility = View.VISIBLE
    }
}
