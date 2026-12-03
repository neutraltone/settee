<script setup lang="ts">
import type { ContentNavigationItem } from '@nuxt/content'

const title = 'Settee: a calm IPTV player for a Fire TV Stick'
const description = 'A calm, comfortable IPTV player for a Fire TV Stick. It also runs on Android TV, phones and tablets.'
const repo = 'https://github.com/neutraltone/settee'

useSeoMeta({ title, titleTemplate: '%s', description, ogTitle: title, ogDescription: description })

const refusals = [
  {
    name: 'No channels',
    text: 'Settee is a player. You bring a service you already pay for.',
  },
  {
    name: 'No account',
    text: 'There\'s nothing to sign up for. Your provider details never leave your devices.',
  },
  {
    name: 'No server',
    text: 'Syncing happens directly between your devices, or through your own network drive.',
  },
]

// From the docs menu, so a new guide appears here on its own.
const navigation = inject<Ref<ContentNavigationItem[]>>('navigation')
const guides = computed(() => flattenNavigation(navigation?.value).filter(page => page.path !== '/docs'))
</script>

<template>
  <div class="overflow-x-clip">
    <UContainer class="pt-14 sm:pt-20">
      <h1 class="max-w-[17ch] text-[clamp(2.5rem,6.5vw,4.5rem)] leading-[1.08] text-highlighted text-balance">
        A calm, comfortable IPTV player for a Fire TV Stick
      </h1>
      <p class="mt-6 max-w-[58ch] text-xl leading-relaxed text-muted">
        Settee plays the TV you already pay for. It's built for a remote first, and it also runs on Android TV,
        phones and tablets.
      </p>
      <div class="mt-8 flex flex-wrap gap-3">
        <UButton
          to="/docs/install"
          size="xl"
        >
          Install Settee
        </UButton>
        <UButton
          to="/docs"
          size="xl"
          color="neutral"
          variant="soft"
        >
          Read the docs
        </UButton>
      </div>
      <img
        src="/images/front/live-tv.webp"
        alt="Live TV on Settee: the guide, with the first channel highlighted and what's on now above it"
        width="1920"
        height="1080"
        fetchpriority="high"
        class="highlighted mt-14 h-auto w-full"
      >
    </UContainer>

    <section aria-labelledby="does">
      <UContainer class="pt-24 sm:pt-32">
        <h2
          id="does"
          class="text-4xl text-highlighted sm:text-5xl"
        >
          What it does
        </h2>

        <div class="mt-12">
          <div class="grid gap-x-12 gap-y-4 md:grid-cols-2">
            <h3 class="text-2xl text-highlighted">
              Watching
            </h3>
            <div class="max-w-[68ch] space-y-4 text-lg leading-relaxed">
              <p>
                Home opens on what you're partway through, your favourites and what's been added recently. Live TV
                has a guide you move around by programme. Movies and Shows have big artwork and a row for every genre.
              </p>
              <p>
                The player resumes where you left off, plays the next episode on its own, and keeps your subtitle
                language from one title to the next. There's live pause, a sleep timer and picture-in-picture, and
                catch-up where your provider offers it.
              </p>
            </div>
          </div>
          <div class="mt-8 grid gap-x-12 gap-y-4 md:grid-cols-2">
            <img
              src="/images/front/home.webp"
              alt="Home: Continue watching, then Recently added movies"
              width="1920"
              height="1080"
              loading="lazy"
              class="shot"
            >
            <img
              src="/images/front/film.webp"
              alt="A film's page, with its story, cast and a Resume button"
              width="1920"
              height="1080"
              loading="lazy"
              class="shot"
            >
          </div>
        </div>

        <div class="mt-20 grid gap-x-12 gap-y-8 md:grid-cols-2">
          <div class="flex flex-col">
            <h3 class="text-2xl text-highlighted">
              Recording
            </h3>
            <p class="mt-4 max-w-[60ch] text-lg leading-relaxed">
              Record to the device, a USB drive or a drive on your network. Book from the guide, or record a whole
              series, and play recordings back with full seeking. Reminders tell you when a programme is about to
              start, and can switch to it for you.
            </p>
            <div class="mt-auto pt-8">
              <img
                src="/images/front/recordings.webp"
                alt="Recordings: coming up, recorded and series links"
                width="1920"
                height="1080"
                loading="lazy"
                class="shot"
              >
            </div>
          </div>
          <div class="flex flex-col max-md:mt-8">
            <h3 class="text-2xl text-highlighted">
              On every screen in the house
            </h3>
            <p class="mt-4 max-w-[60ch] text-lg leading-relaxed">
              What you've watched and starred stays the same on every TV and phone. Your devices share it over your
              own wifi or Tailscale, or through your network drive. Everyone can have a profile, with their own
              favourites and Continue Watching.
            </p>
            <div class="mt-auto pt-8">
              <img
                src="/images/front/your-devices.webp"
                alt="Settings: Your devices, where you share from this device or get from another"
                width="1920"
                height="1080"
                loading="lazy"
                class="shot"
              >
            </div>
          </div>
        </div>
        <p class="mt-6 text-muted">
          The films are the Blender Foundation's open films (CC BY) and classics whose posters are in the public
          domain.
          <a
            :href="`${repo}/blob/main/app/src/test/resources/readme/CREDITS.md`"
            class="underline underline-offset-4 hover:text-highlighted"
          >Artwork credits</a>
        </p>
      </UContainer>
    </section>

    <section aria-labelledby="does-not">
      <UContainer class="pt-24 sm:pt-32">
        <h2
          id="does-not"
          class="text-4xl text-highlighted sm:text-5xl"
        >
          What it won't do
        </h2>
        <dl class="mt-10 grid gap-8 md:grid-cols-3 md:gap-12">
          <div
            v-for="refusal in refusals"
            :key="refusal.name"
          >
            <dt class="font-serif text-2xl text-highlighted">
              {{ refusal.name }}
            </dt>
            <dd class="mt-3 max-w-[40ch] text-lg leading-relaxed text-muted text-pretty">
              {{ refusal.text }}
            </dd>
          </div>
        </dl>
      </UContainer>
    </section>

    <section
      aria-labelledby="install"
      class="mt-24 bg-muted sm:mt-32"
    >
      <UContainer class="py-20 sm:py-28">
        <h2
          id="install"
          class="text-4xl text-highlighted sm:text-5xl"
        >
          Install it
        </h2>
        <p class="mt-6 max-w-[58ch] text-lg leading-relaxed">
          On your Fire TV Stick, open the Downloader app and type this code:
        </p>
        <p class="-ml-[0.03em] mt-4 font-serif text-[clamp(3.5rem,16.5vw,11rem)] leading-none tracking-[0.02em] text-primary">
          6405610
        </p>
        <p class="mt-8 max-w-[58ch] text-lg leading-relaxed text-muted">
          The guide shows you how to get Downloader and let it install apps. Once it's installed, Settee offers each
          new release itself.
        </p>
        <UButton
          to="/docs/install"
          size="xl"
          class="mt-8"
        >
          Read the install guide
        </UButton>
      </UContainer>
    </section>

    <UContainer class="grid gap-16 py-24 sm:py-32 md:grid-cols-2 md:gap-12">
      <section aria-labelledby="privacy">
        <h2
          id="privacy"
          class="text-3xl text-highlighted"
        >
          Privacy
        </h2>
        <p class="mt-5 max-w-[52ch] text-lg leading-relaxed">
          Settee collects nothing about you unless you choose to send a crash or error report.
        </p>
        <NuxtLink
          to="/docs/privacy"
          class="text-link"
        >
          Read the privacy page
        </NuxtLink>
      </section>
      <section aria-labelledby="open-source">
        <h2
          id="open-source"
          class="text-3xl text-highlighted"
        >
          Open source
        </h2>
        <p class="mt-5 max-w-[52ch] text-lg leading-relaxed">
          Settee is free software under the GPL-3.0. It started as a fork of
          <a
            href="https://github.com/opentvproject/opentv"
            class="underline underline-offset-4 hover:text-primary"
          >OpenTV</a>,
          and the OpenTV contributors' copyright stays in each file.
        </p>
        <a
          :href="repo"
          class="text-link"
        >See Settee on GitHub</a>
      </section>
    </UContainer>

    <section aria-labelledby="guides">
      <UContainer class="pb-24 sm:pb-32">
        <h2
          id="guides"
          class="text-3xl text-highlighted"
        >
          Find your way around
        </h2>
        <ul class="mt-6 columns-1 gap-12 sm:columns-2 lg:columns-3">
          <li>
            <NuxtLink
              to="/docs"
              class="guide"
            >
              Start here
            </NuxtLink>
          </li>
          <li
            v-for="guide in guides"
            :key="guide.path"
          >
            <NuxtLink
              :to="guide.path"
              class="guide"
            >
              {{ guide.title }}
            </NuxtLink>
          </li>
        </ul>
      </UContainer>
    </section>
  </div>
</template>

<style scoped>
/* The app's Highlight on a card: a coral ring, a dark edge inside it, and one glow (docs/LOOK.md). */
.highlighted {
  border: 2px solid var(--ui-bg);
  border-radius: 10px;
  box-shadow: 0 0 0 4px var(--ui-primary), 0 0 36px 6px color-mix(in srgb, var(--ui-primary) 35%, transparent);
}

/* The screenshots share the page's background, so they need an edge. */
.shot {
  width: 100%;
  height: auto;
  border: 1px solid var(--ui-border);
  border-radius: 10px;
}

.text-link {
  display: inline-block;
  margin-top: 1rem;
  padding-block: 0.5rem;
  color: var(--ui-primary);
  font-size: 1.25rem;
  font-weight: 700;
}

.text-link:hover {
  text-decoration: underline;
  text-underline-offset: 4px;
}

.guide {
  display: block;
  padding-block: 0.75rem;
  border-bottom: 1px solid var(--ui-border);
  font-size: 1.25rem;
  break-inside: avoid;
}

.guide:hover {
  color: var(--ui-primary);
}

.text-link:focus-visible,
.guide:focus-visible {
  border-radius: 10px;
  outline: 2px solid var(--ui-primary);
  outline-offset: 4px;
}
</style>
