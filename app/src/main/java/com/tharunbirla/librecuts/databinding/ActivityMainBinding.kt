package com.tharunbirla.librecuts.databinding

import android.view.LayoutInflater
import android.view.View
import android.view.ViewStub
import android.widget.ImageView
import android.widget.TextView
import com.tharunbirla.librecuts.R

/**
 * Hand-written view holder for activity_main (replaces generated ViewBinding,
 * whose Java worker daemon is unreliable in our local build environment).
 * Home only (4.4): «المزيد» خلف ViewStub تُضخَّم عند أول فتح، فلا
 * تُبنى عناصرها ولا تُبحث عند إقلاع الرئيسية.
 */
class ActivityMainBinding private constructor(val root: View) {
    val btnCollage: View = root.findViewById(R.id.btnCollage)
    val btnImport: View = root.findViewById(R.id.btnImport)
    val btnOpenProject: View = root.findViewById(R.id.btnOpenProject)
    val btnPhoto: View = root.findViewById(R.id.btnPhoto)
    val btnTemplates: View = root.findViewById(R.id.btnTemplates)
    val ivHome: ImageView = root.findViewById(R.id.ivHome)
    val ivMore: ImageView = root.findViewById(R.id.ivMore)
    val layoutHomeContent: View = root.findViewById(R.id.layoutHomeContent)
    val moreStub: ViewStub = root.findViewById(R.id.moreStub)
    val tabHome: View = root.findViewById(R.id.tabHome)
    val tabHomeArea: View = root.findViewById(R.id.tabHomeArea)
    val tabMoreArea: View = root.findViewById(R.id.tabMoreArea)
    val tabMore: View = root.findViewById(R.id.tabMore)
    val tvDraftsDesc: TextView = root.findViewById(R.id.tvDraftsDesc)
    val tvHomeLabel: TextView = root.findViewById(R.id.tvHomeLabel)
    val tvMoreLabel: TextView = root.findViewById(R.id.tvMoreLabel)

    companion object {
        fun inflate(inflater: LayoutInflater): ActivityMainBinding =
            ActivityMainBinding(inflater.inflate(R.layout.activity_main, null, false))
    }
}
