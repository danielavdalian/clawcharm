package app.clawcharm

import android.app.Application
import android.content.res.Configuration
import app.clawcharm.notices.Notif
import app.clawcharm.notices.Widgets
import app.clawcharm.pets.adapters.PetKeeper
import app.clawcharm.shared.language.Language

class App : Application() {
    override fun onCreate() { super.onCreate(); wire(this); PetKeeper.migrate(this); Notif.channels(this); connect(); Widgets.refresh(this) }
    /** Al cambiar el idioma, en la app o en el móvil, cambia también lo que enseña el sistema. */
    fun language() { language.load(); Notif.channels(this); Widgets.refresh(this) }
    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); val was = Language.ui to Language.talk; language.load(); if (was != Language.ui to Language.talk) language() }
}
