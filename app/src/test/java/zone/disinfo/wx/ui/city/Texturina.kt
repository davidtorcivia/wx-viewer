package zone.disinfo.wx.ui.city

/** How broad the letters of the page are, for tests: no test on a computer can ask the phone. */
internal object Texturina {
    /** Width in thousandths of the size of type, letter by letter from the space on, as Texturina has them: the headline, and the small line. */
    class Type(numbers: String, private val degree: Int, private val inches: Int) {
        private val wide = numbers.split(' ').map(String::toInt)

        fun width(text: String) = text.sumOf { if (it == '°') degree else if (it == '″') inches else if (it == '\u00a0') wide[0] else wide[it - ' '] } / 1000.0
    }

    val lead = Type("194 224 337 626 546 970 758 171 300 300 509 493 214 322 218 439 657 429 548 548 606 511 585 500 574 585 218 213 385 493 385 496 948 764 679 657 745 670 618 713 805 385 374 713 595 993 798 737 625 738 697 624 661 758 779 1172 736 662 629 362 439 362 582 601 209 523 558 433 556 451 323 495 583 296 276 562 283 891 590 516 551 538 394 466 326 580 530 836 492 528 461 373 408 373 565", 432, 366)
    val small = Type("212 236 353 653 562 987 782 188 318 318 529 514 224 340 229 461 678 448 569 569 629 531 607 520 595 607 229 223 404 514 404 517 974 775 691 673 760 679 630 725 816 393 385 715 607 1008 813 754 639 754 706 635 668 775 790 1172 749 677 649 380 461 380 603 622 214 536 573 448 570 467 340 514 603 309 289 580 297 916 609 535 568 550 399 487 340 594 551 864 514 547 478 392 427 392 587", 454, 376)

    val ruler = PageLie.Companion.Ruler { text, size, face -> ((if (face === Face.LEAD) lead else small).width(text) * size).toFloat() }
}
