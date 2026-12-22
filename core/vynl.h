#pragma once

char *vynl_run(const char *action, const char *argument, const char *body);
void vynl_free(char *result);
