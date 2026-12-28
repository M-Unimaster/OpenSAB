package com.opensab.sab.session.projection

class ProjectionTimeoutException(message: String) : Exception(message)

class ProjectionRejectedException(
    val status: Int,
    val errorPosition: Int? = null
) : Exception("Projection frame rejected by BTU: status=$status, errorPosition=$errorPosition")
