package com.example.ui.staff

import com.example.data.mobile.session.AuthenticationFailure
import com.example.model.AppLanguage

internal fun authenticationErrorMessage(category: String, language: AppLanguage): String = when (category) {
    AuthenticationFailure.NETWORK -> language.tr("تعذر الاتصال بالخادم. تحقق من اتصالك وحاول مجددًا.", "Cannot reach the server. Check your connection and try again.")
    AuthenticationFailure.SERVICE_DISABLED -> language.tr("الدخول من التطبيق غير مفعّل على الخادم. تواصل مع المسؤول.", "Mobile access is not enabled on the server. Contact your administrator.")
    AuthenticationFailure.CONTRACT -> language.tr("تعذر إكمال إعداد التطبيق مع الخادم. تواصل مع الدعم.", "The app and server could not complete setup. Contact support.")
    AuthenticationFailure.COMPANY_CONFIGURATION -> language.tr("إعداد تطبيق الجوال لمنشأتك غير مكتمل. تواصل مع المسؤول.", "Your company's mobile setup is incomplete. Contact your administrator.")
    AuthenticationFailure.SERVER -> language.tr("الخادم غير متاح مؤقتًا. حاول مجددًا بعد قليل.", "The server is temporarily unavailable. Try again shortly.")
    AuthenticationFailure.RATE_LIMIT -> language.tr("محاولات دخول كثيرة. انتظر قليلًا قبل المحاولة مجددًا.", "Too many sign-in attempts. Wait before trying again.")
    AuthenticationFailure.EXPIRED -> language.tr("انتهت مهلة الدخول. تحقق من ضبط التاريخ والوقت تلقائيًا ثم حاول مجددًا.", "Sign-in expired. Check automatic date and time, then try again.")
    AuthenticationFailure.STORAGE -> language.tr("تعذر استخدام التخزين الآمن للدخول. حاول مجددًا أو تواصل مع الدعم.", "Secure sign-in storage is unavailable. Try again or contact support.")
    else -> language.tr("تعذر إكمال الطلب. حاول مجددًا.", "Could not complete the request. Try again")
}
