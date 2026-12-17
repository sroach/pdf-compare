package gy.roach.pdfcompare

interface Platform {
    val name: String
}

expect fun getPlatform(): Platform
