package com.example.agrovision

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.example.agrovision.databinding.ActivityDiseaseInfoBinding

class DiseaseInfoActivity : AppCompatActivity() {

    private lateinit var binding: ActivityDiseaseInfoBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDiseaseInfoBinding.inflate(layoutInflater)
        setContentView(binding.root)
    }
}
