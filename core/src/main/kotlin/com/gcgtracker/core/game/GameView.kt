package com.gcgtracker.core.game

internal fun TableCard.toView() = CardView(this, Stats.of(this))
