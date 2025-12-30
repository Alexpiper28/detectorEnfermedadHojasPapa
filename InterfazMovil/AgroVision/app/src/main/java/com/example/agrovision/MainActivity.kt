package com.example.agrovision

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.example.agrovision.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        binding.liveDetectionButton.setOnClickListener {
            val intent = Intent(this, CameraActivity::class.java)
            intent.putExtra("detectionMode", "live")
            startActivity(intent)
        }

        binding.scanPhotoButton.setOnClickListener {
            val intent = Intent(this, CameraActivity::class.java)
            intent.putExtra("detectionMode", "photo")
            startActivity(intent)
        }

        binding.diseaseInfoButton.setOnClickListener {
            val intent = Intent(this, DiseaseInfoActivity::class.java)
            startActivity(intent)
        }
    }
}
