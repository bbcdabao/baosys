import mitt from 'mitt'

type Events = {
  'go-login': void
}

export default mitt<Events>()
