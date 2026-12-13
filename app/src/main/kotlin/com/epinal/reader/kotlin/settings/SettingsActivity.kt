package com.epinal.reader.kotlin.settings

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceManager
import com.epinal.reader.kotlin.App
import com.epinal.reader.kotlin.BuildConfig
import com.epinal.reader.kotlin.R
import com.epinal.reader.kotlin.databinding.ActivitySettingsBinding
import com.epinal.reader.kotlin.update.Updater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Paramètres : apparence (clair / sombre / confort visuel), gestion des
 * catégories, vérification des mises à jour, à propos.
 */
class SettingsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.toolbar.setNavigationOnClickListener { finish() }
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.settingsContainer, SettingsFragment())
                .commit()
        }
    }
}

class SettingsFragment : PreferenceFragmentCompat() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.preferences, rootKey)

        findPreference<Preference>("categories")?.setOnPreferenceClickListener {
            startActivity(Intent(requireContext(), CategoriesActivity::class.java))
            true
        }
        findPreference<Preference>("update")?.setOnPreferenceClickListener {
            checkUpdate()
            true
        }
        findPreference<Preference>("about")?.summary =
            getString(R.string.app_name) + " — " + BuildConfig.VERSION_NAME
    }

    private fun checkUpdate() {
        Toast.makeText(requireContext(), R.string.verification, Toast.LENGTH_SHORT).show()
        scope.launch {
            try {
                val update = Updater.check(requireContext())
                if (update == null) {
                    Toast.makeText(requireContext(), R.string.aucune_mise_a_jour, Toast.LENGTH_LONG).show()
                } else {
                    Updater.downloadAndInstall(requireContext(), update) { progress ->
                        // progression affichée par le toast d'installation
                    }
                }
            } catch (e: Exception) {
                androidx.appcompat.app.AlertDialog.Builder(requireContext())
                    .setTitle(R.string.erreur)
                    .setMessage(e.message)
                    .setPositiveButton(R.string.ok, null)
                    .show()
            }
        }
    }
}
