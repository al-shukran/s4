/*
 * Copyright (C) 2026 The S4 project contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.s4.ui

/**
 * The words in typed or pasted text: split at every run of whitespace as
 * [Char.isWhitespace] defines it, Unicode spaces such as U+00A0 included. The
 * entry fields use the same test to end a word (S4 #62). Every word split in
 * seed and share entry goes through here.
 */
internal fun splitWords(text: String): List<String> = text.split(WORD_GAP).filter { it.isNotEmpty() }

/** Exactly the characters for which [Char.isWhitespace] is true on the JVM. */
private val WORD_GAP = Regex("[\\p{javaWhitespace}\\p{javaSpaceChar}]+")
