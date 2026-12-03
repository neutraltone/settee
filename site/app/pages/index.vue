<script setup lang="ts">
const title = 'Settee'
const description = 'An IPTV player for Android TV, Fire TV, phones and tablets.'

useSeoMeta({ title, titleTemplate: '%s', description, ogTitle: title, ogDescription: description })
</script>

<template>
  <UContainer class="py-24 text-center">
    <img
      src="/brand/settee-icon.svg"
      alt=""
      class="mx-auto size-24"
    >
    <h1 class="mt-8 text-5xl text-highlighted">
      {{ title }}
    </h1>
    <p class="mt-4 text-xl text-muted">
      {{ description }}
    </p>
    <UButton
      to="/docs"
      size="xl"
      class="mt-8"
    >
      Read the docs
    </UButton>
  </UContainer>
</template>
